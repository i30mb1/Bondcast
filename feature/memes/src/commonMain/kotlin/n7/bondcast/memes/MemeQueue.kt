package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.logging.Log
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class QueueState(val playing: MemeOnAir? = null, val waiting: Int = 0, val dropped: Int = 0)

/**
 * Очередь мемов: docs/memes.md, «Очередь». Зовут из одного потока — того же, на котором работает [scope]; дети [scope] не
 * должны ронять друг друга (SupervisorJob).
 *
 * @param tell что стало с заказом. Зовётся на пути мема, поэтому ждать в нём нельзя.
 */
internal class MemeQueue(
    private val scope: CoroutineScope,
    private val player: MemePlayer,
    private val volume: () -> Float,
    private val time: TimeSource = TimeSource.Monotonic,
    private val tell: (RewardOrder, MemeFate) -> Unit = { _, _ -> },
) {
    /** @param order null — проба. */
    private class Entry(val meme: Meme, val order: RewardOrder?, val at: TimeMark) {
        var prepared: PreparedMeme? = null

        /** С каких пор ждёт, что зритель снова его увидит; null — ждёт только своей очереди. */
        var heldSince: TimeMark? = null
        var isSkipped = false
        val isProbe get() = order == null
    }

    private val current = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = current.asStateFlow()

    private val waiting = ArrayList<Entry>()

    /** Последние заказы и дошло ли у них до мема. */
    private val seen = LinkedHashMap<String, Boolean>()
    private var air = AirState.OFF

    /** Играющий мем вместе с паузой после него. */
    private var busy: Job? = null
    private var sounding: Job? = null
    private var onStage: Entry? = null
    private var expiry: Job? = null

    /** @param meme null — к этой награде мема нет. */
    fun order(order: RewardOrder, meme: Meme?) {
        val name = "«${order.rewardTitle}»"
        if (order.id in seen) return Log.i(TAG, "$name: этот заказ уже был")
        remember(order.id)
        val age = (order.sentAtMs - order.redeemedAtMs).milliseconds
        when {
            meme == null -> drop(order, MemeFate.NO_MEME, "мема нет")
            age > MAX_AGE -> drop(order, MemeFate.TOO_OLD, "заказ старый, $age")
            air == AirState.OFF -> drop(order, MemeFate.NO_AIR, "эфира нет")
            waiting.sumOf { it.meme.durationMs } + meme.durationMs > MAX_WAITING.inWholeMilliseconds -> {
                drop(order, MemeFate.QUEUE_FULL, "очередь полная")
                current.update { it.copy(dropped = it.dropped + 1) }
            }
            else -> {
                waiting += Entry(meme, order, time.markNow()).also { if (!canPlay(it)) it.heldSince = it.at }
                watchHeld()
                next()
            }
        }
    }

    private fun drop(order: RewardOrder, fate: MemeFate, why: String) {
        Log.i(TAG, "«${order.rewardTitle}»: $why")
        tell(order, fate)
    }

    private fun remember(orderId: String) {
        seen[orderId] = false
        if (seen.size > REMEMBERED) seen.remove(seen.keys.first())
    }

    /** Больше не играть этот заказ. false — поздно: он уже играет или сыграл. */
    fun withdraw(orderId: String): Boolean {
        if (seen[orderId] == true) return false
        remember(orderId)
        waiting.firstOrNull { it.order?.id == orderId }?.let { entry ->
            entry.prepared?.close()
            waiting -= entry
            next()
        }
        return true
    }

    /** Проба идёт без очереди. Новая сменяет прежнюю: вне эфира сразу, в эфире — ту, что ещё ждёт. */
    fun probe(meme: Meme) {
        if (air == AirState.OFF) stop()
        // на каждую ждущую уже выделена память под кадры, а нажать «сыграть» можно и двадцать раз подряд
        waiting.filter { it.isProbe }.forEach { it.prepared?.close() }
        waiting.removeAll { it.isProbe }
        waiting.add(0, Entry(meme, null, time.markNow()))
        next()
    }

    fun air(state: AirState) {
        if (state == air) return
        val previous = air
        air = state
        if (previous == AirState.OFF) current.update { it.copy(dropped = 0) }
        if (state == AirState.OFF) clear(MemeFate.NO_AIR)
        waiting.forEach { it.heldSince = if (canPlay(it)) null else it.heldSince ?: time.markNow() }
        watchHeld()
        next()
    }

    /** Оборвать только играющий мем: те, кто ждёт, сыграют дальше. */
    fun skip() {
        onStage?.isSkipped = true
        sounding?.cancel()
    }

    fun stop() = clear(MemeFate.STOPPED)

    /** @param fate что сказать о тех, кто ждал. Играющий оборван в любом случае. */
    private fun clear(fate: MemeFate) {
        // сам мем первым: иначе следующий начался бы раньше, чем этот замолчал
        sounding?.cancel()
        busy?.cancel()
        busy = null
        waiting.forEach { entry ->
            entry.prepared?.close()
            entry.order?.let { tell(it, fate) }
        }
        waiting.clear()
        expiry?.cancel()
        current.update { it.copy(playing = null, waiting = 0) }
    }

    /** Дойдёт ли мем до зрителя прямо сейчас. Пробу смотрит сам стример. */
    private fun canPlay(entry: Entry): Boolean =
        entry.isProbe || air == AirState.LIVE || air == AirState.NO_PICTURE && entry.meme.sound != null

    private fun next() {
        val first = waiting.firstOrNull(::canPlay)
        if (first != null && busy == null) {
            waiting -= first
            start(first)
        }
        // следующий готовим заранее: он начнётся без загрузки и распаковки
        waiting.firstOrNull { canPlay(it) || air == AirState.WAITING }?.let { if (it.prepared == null) it.prepared = player.prepare(it.meme) }
        current.update { it.copy(waiting = waiting.size) }
    }

    private fun start(entry: Entry) {
        val meme = entry.meme
        val waitedMs = entry.at.elapsedNow().inWholeMilliseconds
        val prepared = entry.prepared ?: player.prepare(meme)
        onStage = entry
        val onAir = MemeOnAir(meme.title, entry.order?.userName.orEmpty(), hasSound = meme.sound != null)
        current.update { it.copy(playing = onAir) }
        entry.order?.let { order ->
            if (order.id in seen) seen[order.id] = true
            tell(order, MemeFate.STARTED)
        }
        // сразу, не дожидаясь очереди диспетчера: «Стоп» до первого шага не закрыл бы мем
        busy = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // отдельно от этой корутины: завис — бросаем и идём дальше, а не ждём, пока отвиснет
            val work = scope.async { prepared.play(volume()) }
            sounding = work
            var problem: String? = "оборван"
            var fate = MemeFate.STOPPED
            try {
                val isOver = withTimeoutOrNull(meme.durationMs.milliseconds + HANG_AFTER) {
                    work.join()
                    true
                }
                problem = if (isOver == null) "завис" else work.getCompletionExceptionOrNull()?.let { "не сыграл, ${it.message}" }
                // сломался на полпути — зритель своё уже получил, и сами баллы за это не возвращаем
                fate = when {
                    problem == null -> MemeFate.PLAYED
                    entry.isSkipped -> MemeFate.STOPPED
                    prepared.timings != MemeTimings() -> MemeFate.PLAYED
                    else -> MemeFate.FAILED
                }
            } finally {
                work.cancel()
                prepared.close()
                report(entry, waitedMs, prepared.timings, problem)
                entry.order?.let { tell(it, fate) }
                // после «Стоп» здесь может играть уже другой
                current.update { if (it.playing === onAir) it.copy(playing = null) else it }
            }
            delay(PAUSE)
            busy = null
            next()
        }
    }

    private fun report(entry: Entry, waitedMs: Long, timings: MemeTimings, problem: String?) {
        val order = entry.order
        val parts = listOfNotNull(
            if (order == null) "проба" else "от Twitch ${order.receivedAtMs - order.sentAtMs} мс, в очереди $waitedMs мс",
            entry.meme.sound?.let { "звук ${timings.soundMs?.let { ms -> "через $ms мс" } ?: "не начался"}" },
            entry.meme.frames?.let { "кадр ${timings.pictureMs?.let { ms -> "через $ms мс" } ?: "не показан"}" },
            problem,
        )
        Log.i(TAG, "«${entry.meme.title}»: ${parts.joinToString()}")
    }

    /** Зритель так и не увидит — заказы, прождавшие своё, отбрасываем по одному. */
    private fun watchHeld() {
        expiry?.cancel()
        if (waiting.none { it.heldSince != null }) return
        expiry = scope.launch {
            while (true) {
                val oldest = waiting.mapNotNull { it.heldSince?.elapsedNow() }.maxOrNull() ?: break
                delay(MAX_HELD - oldest)
                val late = waiting.filter { entry -> entry.heldSince?.let { it.elapsedNow() >= MAX_HELD } == true }
                if (late.isEmpty()) continue
                Log.i(TAG, "зритель не видит эфир дольше $MAX_HELD: отброшено ${late.size}")
                late.forEach { entry ->
                    entry.prepared?.close()
                    entry.order?.let { tell(it, MemeFate.NO_AIR) }
                }
                waiting -= late.toSet()
                current.update { it.copy(dropped = it.dropped + late.size) }
                next()
            }
        }
    }

    private companion object {
        const val TAG = "Memes"
        const val REMEMBERED = 500
        val MAX_AGE = 2.minutes
        val MAX_WAITING = 2.minutes
        val MAX_HELD = 60.seconds
        val HANG_AFTER = 3.seconds
        val PAUSE = 300.milliseconds
    }
}
