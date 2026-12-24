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
 */
internal class MemeQueue(
    private val scope: CoroutineScope,
    private val player: MemePlayer,
    private val volume: () -> Float,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    /** @param order null — проба. */
    private class Entry(val meme: Meme, val order: RewardOrder?, val at: TimeMark) {
        var prepared: PreparedMeme? = null

        /** С каких пор ждёт возвращения эфира; null — ждёт только своей очереди. */
        var heldSince: TimeMark? = null
        val isProbe get() = order == null
    }

    private val current = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = current.asStateFlow()

    private val waiting = ArrayList<Entry>()
    private val seen = LinkedHashSet<String>()
    private var air = AirState.OFF

    /** Играющий мем вместе с паузой после него. */
    private var busy: Job? = null
    private var sounding: Job? = null
    private var expiry: Job? = null

    /** @param meme null — к этой награде мема нет. */
    fun order(order: RewardOrder, meme: Meme?) {
        val name = "«${order.rewardTitle}»"
        if (!seen.add(order.id)) return Log.i(TAG, "$name: этот заказ уже был")
        if (seen.size > REMEMBERED) seen.remove(seen.first())
        val age = (order.sentAtMs - order.redeemedAtMs).milliseconds
        when {
            meme == null -> Log.i(TAG, "$name: мема нет")
            age > MAX_AGE -> Log.i(TAG, "$name: заказ старый, $age")
            air == AirState.OFF -> Log.i(TAG, "$name: эфира нет")
            waiting.sumOf { it.meme.durationMs } + meme.durationMs > MAX_WAITING.inWholeMilliseconds -> {
                Log.i(TAG, "$name: очередь полная")
                current.update { it.copy(dropped = it.dropped + 1) }
            }
            else -> {
                waiting += Entry(meme, order, time.markNow()).also { if (air == AirState.WAITING) it.heldSince = it.at }
                watchHeld()
                next()
            }
        }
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
        when (state) {
            AirState.OFF -> stop()
            AirState.LIVE -> waiting.forEach { it.heldSince = null }
            AirState.WAITING -> waiting.forEach { it.heldSince = time.markNow() }
        }
        watchHeld()
        next()
    }

    fun stop() {
        // сам мем первым: иначе следующий начался бы раньше, чем этот замолчал
        sounding?.cancel()
        busy?.cancel()
        busy = null
        waiting.forEach { it.prepared?.close() }
        waiting.clear()
        expiry?.cancel()
        current.update { it.copy(playing = null, waiting = 0) }
    }

    private fun next() {
        val first = waiting.firstOrNull()
        if (first != null && busy == null && (first.isProbe || air == AirState.LIVE)) {
            waiting.removeAt(0)
            start(first)
        }
        // следующий готовим заранее: он начнётся без загрузки и распаковки
        waiting.firstOrNull()?.let { if (it.prepared == null) it.prepared = player.prepare(it.meme) }
        current.update { it.copy(waiting = waiting.size) }
    }

    private fun start(entry: Entry) {
        val meme = entry.meme
        val waitedMs = entry.at.elapsedNow().inWholeMilliseconds
        val prepared = entry.prepared ?: player.prepare(meme)
        val onAir = MemeOnAir(meme.title, entry.order?.userName.orEmpty(), hasSound = meme.sound != null)
        current.update { it.copy(playing = onAir) }
        // сразу, не дожидаясь очереди диспетчера: «Стоп» до первого шага не закрыл бы мем
        busy = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // отдельно от этой корутины: завис — бросаем и идём дальше, а не ждём, пока отвиснет
            val work = scope.async { prepared.play(volume()) }
            sounding = work
            var problem: String? = "оборван"
            try {
                val isOver = withTimeoutOrNull(meme.durationMs.milliseconds + HANG_AFTER) {
                    work.join()
                    true
                }
                problem = if (isOver == null) "завис" else work.getCompletionExceptionOrNull()?.let { "не сыграл, ${it.message}" }
            } finally {
                work.cancel()
                prepared.close()
                report(entry, waitedMs, prepared.timings, problem)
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

    /** Эфир не возвращается — заказы, прождавшие своё, отбрасываем по одному. */
    private fun watchHeld() {
        expiry?.cancel()
        if (air != AirState.WAITING) return
        expiry = scope.launch {
            while (true) {
                val oldest = waiting.mapNotNull { it.heldSince?.elapsedNow() }.maxOrNull() ?: break
                delay(MAX_HELD - oldest)
                val late = waiting.filter { entry -> entry.heldSince?.let { it.elapsedNow() >= MAX_HELD } == true }
                if (late.isEmpty()) continue
                Log.i(TAG, "эфира нет дольше $MAX_HELD: отброшено ${late.size}")
                late.forEach { it.prepared?.close() }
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
