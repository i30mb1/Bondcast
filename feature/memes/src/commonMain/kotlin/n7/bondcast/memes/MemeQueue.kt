package n7.bondcast.memes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class QueueState(val playing: MemeOnAir? = null, val waiting: Int = 0, val dropped: Int = 0)

/**
 * Очередь мемов: docs/memes.md, «Очередь». Зовут из потока [line].
 *
 * @param line общая очередь эфира: в ней вперёд мемов идут донаты.
 * @param tell что стало с заказом. Зовётся на пути мема, поэтому ждать в нём нельзя.
 */
internal class MemeQueue(
    private val line: StageLine,
    private val player: MemePlayer,
    private val volume: () -> Float,
    private val time: TimeSource = TimeSource.Monotonic,
    private val tell: (RewardOrder, MemeFate) -> Unit = { _, _ -> },
) : StageSource {

    /** Кроме мемов, в эфире никто не звучит. */
    constructor(
        scope: CoroutineScope,
        player: MemePlayer,
        volume: () -> Float,
        time: TimeSource = TimeSource.Monotonic,
        tell: (RewardOrder, MemeFate) -> Unit = { _, _ -> },
    ) : this(StageLine(scope), player, volume, time, tell)

    /** @param order null — проба. @param message прочесть после мема. */
    private class Entry(val meme: Meme, val order: RewardOrder?, val message: ViewerMessage?, val at: TimeMark) {
        var prepared: PreparedMeme? = null

        /** С каких пор ждёт, что зритель снова его увидит; null — ждёт только своей очереди. */
        var heldSince: TimeMark? = null

        /** Мем отыграл, или его и не было: осталось только сообщение. */
        var isMemeOver = meme.isOnlySpeech

        /** Показался ли эффект на лицах. null — его в заказе нет, или до него ещё не дошло. */
        var isFaceShown: Boolean? = if (meme.isFaceAbsent) false else null
        val isProbe get() = order == null
        private val memeMs = meme.durationMs + if (meme.face != null) FaceStage.SEARCH_MS else 0
        val durationMs get() = (if (isMemeOver) 0 else memeMs) + (message?.durationMs ?: 0)

        /** Платят за эффект на лицах: без него заказ не показан, даже если сообщение дошло. @param other судьба заказа без эффекта. */
        fun fate(other: MemeFate): MemeFate = when (isFaceShown) {
            null -> other
            false -> MemeFate.FAILED
            true -> if (other == MemeFate.STOPPED) other else MemeFate.PLAYED
        }

        fun close() {
            prepared?.close()
            message?.close()
        }
    }

    private val current = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = current.asStateFlow()

    private val waiting = ArrayList<Entry>()

    /** Последние заказы и дошло ли у них до мема. */
    private val seen = LinkedHashMap<String, Boolean>()
    private val air get() = line.air
    private var expiry: Job? = null

    init {
        line.join(this)
    }

    /** @param meme null — к этой награде мема нет. @param message null — читать не просили или нечего. */
    fun order(order: RewardOrder, meme: Meme?, message: ViewerMessage? = null) {
        val name = "«${order.rewardTitle}»"
        if (order.id in seen) return Log.i(TAG, "$name: этот заказ уже был")
        remember(order.id)
        val age = (order.sentAtMs - order.redeemedAtMs).milliseconds
        when {
            meme == null -> drop(order, MemeFate.NO_MEME, "мема нет")
            meme.isOnlySpeech && message == null -> drop(order, MemeFate.FAILED, "читать нечего")
            age > MAX_AGE -> drop(order, MemeFate.TOO_OLD, "заказ старый, $age")
            air == AirState.OFF -> drop(order, MemeFate.NO_AIR, "эфира нет")
            waiting.sumOf { it.durationMs } + meme.durationMs + (message?.durationMs ?: 0) > MAX_WAITING.inWholeMilliseconds -> {
                drop(order, MemeFate.QUEUE_FULL, "очередь полная")
                current.update { it.copy(dropped = it.dropped + 1) }
            }
            else -> {
                waiting += Entry(meme, order, message, time.markNow()).also { if (!canPlay(it)) it.heldSince = it.at }
                watchHeld()
                line.next()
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
            entry.close()
            waiting -= entry
            line.next()
        }
        return true
    }

    /** Проба идёт без очереди. Новая сменяет прежнюю: вне эфира сразу, в эфире — ту, что ещё ждёт. */
    fun probe(meme: Meme, message: ViewerMessage? = null) {
        if (air == AirState.OFF) stop()
        // на каждую ждущую уже выделена память под кадры, а нажать «сыграть» можно и двадцать раз подряд
        waiting.filter { it.isProbe }.forEach { it.close() }
        waiting.removeAll { it.isProbe }
        waiting.add(0, Entry(meme, null, message, time.markNow()))
        line.next()
    }

    /** Говорит всем, кто стоит в общей очереди. */
    fun air(state: AirState, unseenMs: Long = 0) = line.air(state, unseenMs)

    override fun airChanged(previous: AirState, unseenMs: Long) {
        if (previous == AirState.OFF) current.update { it.copy(dropped = 0) }
        if (air == AirState.OFF) {
            line.stop(this)
            forget(MemeFate.NO_AIR)
        }
        waiting.forEach { it.heldSince = if (canPlay(it)) null else it.heldSince ?: time.markNow() }
        watchHeld()
    }

    /** Оборвать только играющий мем: те, кто ждёт, сыграют дальше. */
    fun skip() = line.skip(this)

    /** Замолчать мемам. Донаты это не трогает. */
    fun stop() {
        // сам мем первым: иначе следующий начался бы раньше, чем этот замолчал
        line.stop(this)
        forget(MemeFate.STOPPED)
        line.next()
    }

    /** Замолчать всем, кто звучит в эфире. */
    fun stopAll() = line.stop()

    override fun clear() = forget(MemeFate.STOPPED)

    /** @param fate что сказать о тех, кто ждал. */
    private fun forget(fate: MemeFate) {
        waiting.forEach { entry ->
            entry.close()
            entry.order?.let { tell(it, entry.fate(fate)) }
        }
        waiting.clear()
        expiry?.cancel()
        current.update { it.copy(playing = null, waiting = 0) }
    }

    /** Мем сыграл, а связь оборвалась. Сообщение ждёт её первым и по тем же правилам, что и любой заказ. */
    private fun putBack(entry: Entry) {
        entry.order?.let { remember(it.id) }
        entry.heldSince = if (canPlay(entry)) null else time.markNow()
        waiting.add(0, entry)
        watchHeld()
    }

    /** Дойдёт ли мем до зрителя прямо сейчас. Пробу смотрит сам стример. */
    private fun canPlay(entry: Entry): Boolean =
        entry.isProbe || air == AirState.LIVE || air == AirState.NO_PICTURE && (entry.message != null || entry.meme.isHeardAlone)

    override fun take(): StageTurn? {
        val entry = waiting.firstOrNull(::canPlay) ?: return null
        waiting -= entry
        return Turn(entry)
    }

    override fun moved() {
        // следующий готовим заранее: он начнётся без загрузки и распаковки
        waiting.firstOrNull { canPlay(it) || air == AirState.WAITING }?.let { next ->
            if (next.prepared == null && !next.isMemeOver) next.prepared = player.prepare(next.meme)
            // пока связи нет, компьютер не ответит, и сообщение досталось бы голосу телефона
            if (air != AirState.WAITING) next.message?.prepare()
        }
        current.update { it.copy(waiting = waiting.size) }
    }

    private inner class Turn(private val entry: Entry) : StageTurn {

        private val meme = entry.meme
        private val message = entry.message?.also { it.prepare() }
        private val prepared = entry.prepared ?: if (entry.isMemeOver) null else player.prepare(meme)
        private val waitedMs = entry.at.elapsedNow().inWholeMilliseconds
        private val onAir = MemeOnAir(meme.title, entry.order?.userName.orEmpty(), hasSound = meme.sound != null || message != null)

        /** Мем кончился без связи: сообщение ушло бы в никуда. */
        private var isCutOff = false
        override val durationMs: Long get() = entry.durationMs

        override fun started() {
            current.update { it.copy(playing = onAir) }
            entry.order?.let { order ->
                if (order.id in seen) seen[order.id] = true
                tell(order, MemeFate.STARTED)
            }
        }

        override suspend fun play() {
            // без камеры немой мем — просто тишина перед сообщением, а эффекту не найти лица
            val isUnseen = message != null && !meme.isHeardAlone && air == AirState.NO_PICTURE
            val isPlayed = prepared != null && !isUnseen && playMeme(prepared)
            // после обрыва связи сюда приходят второй раз, уже только с сообщением: что стало с эффектом, решено в первый
            if (meme.face != null && !entry.isMemeOver) entry.isFaceShown = isPlayed || prepared?.hasBegun == true
            isCutOff = message != null && !entry.isProbe && air == AirState.WAITING
            if (!isCutOff) message?.play(volume(), withCard = air != AirState.NO_PICTURE, withChime = !isPlayed)
        }

        /** false — мем сломан, но сообщение ещё можно прочесть. */
        private suspend fun playMeme(prepared: PreparedMeme): Boolean = try {
            prepared.play(volume())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (message == null) throw e
            Log.w(TAG, "«${meme.title}»: мем не сыграл, читаем сообщение", e)
            false
        } finally {
            // сейчас, а не после речи: незакрытый мем распаковывал бы кадры и дальше
            prepared.close()
        }

        override fun ended(end: TurnEnd) {
            // после «Стоп» здесь может играть уже другой
            current.update { if (it.playing === onAir) it.copy(playing = null) else it }
            if (end == TurnEnd.Done && isCutOff) {
                report(entry, waitedMs, prepared?.timings ?: MemeTimings(), "связи нет, сообщение ждёт")
                entry.prepared = null
                entry.isMemeOver = true
                return putBack(entry)
            }
            entry.prepared = prepared
            entry.close()
            val problem = when (end) {
                TurnEnd.Done -> null
                TurnEnd.Stopped -> "оборван"
                TurnEnd.Hung -> "завис"
                is TurnEnd.Failed -> "не сыграл, ${end.why?.message}"
            }
            report(entry, waitedMs, prepared?.timings ?: MemeTimings(), problem)
            val fate = when {
                end == TurnEnd.Done -> MemeFate.PLAYED
                end == TurnEnd.Stopped -> MemeFate.STOPPED
                // сломался на полпути — зритель своё уже получил, и сами баллы за это не возвращаем
                prepared?.hasBegun == true || message?.isDelivered == true -> MemeFate.PLAYED
                else -> MemeFate.FAILED
            }
            entry.order?.let { tell(it, entry.fate(fate)) }
        }
    }

    /** Зритель успел что-то увидеть или услышать. */
    private val PreparedMeme.hasBegun get() = timings != MemeTimings()

    private fun report(entry: Entry, waitedMs: Long, timings: MemeTimings, problem: String?) {
        val order = entry.order
        val meme = entry.meme.takeUnless { entry.isMemeOver }
        val parts = listOfNotNull(
            if (order == null) "проба" else "от Twitch ${order.receivedAtMs - order.sentAtMs} мс, в очереди $waitedMs мс",
            meme?.sound?.let { "звук ${timings.soundMs?.let { ms -> "через $ms мс" } ?: "не начался"}" },
            meme?.frames?.let { "кадр ${timings.pictureMs?.let { ms -> "через $ms мс" } ?: "не показан"}" },
            meme?.face?.let { "лицо ${timings.pictureMs?.let { ms -> "через $ms мс" } ?: "не нашлось"}" },
            entry.message?.let { "сообщение ${if (it.isDelivered) "дошло" else "не дошло"}" },
            "без эффекта заказ не засчитан".takeIf { entry.isFaceShown == false },
            problem,
        )
        Log.i(TAG, "«${entry.meme.title}»: ${parts.joinToString()}")
    }

    /** Зритель так и не увидит — заказы, прождавшие своё, отбрасываем по одному. */
    private fun watchHeld() {
        expiry?.cancel()
        if (waiting.none { it.heldSince != null }) return
        expiry = line.scope.launch {
            while (true) {
                val oldest = waiting.mapNotNull { it.heldSince?.elapsedNow() }.maxOrNull() ?: break
                delay(MAX_HELD - oldest)
                val late = waiting.filter { entry -> entry.heldSince?.let { it.elapsedNow() >= MAX_HELD } == true }
                if (late.isEmpty()) continue
                Log.i(TAG, "зритель не видит эфир дольше $MAX_HELD: отброшено ${late.size}")
                late.forEach { entry ->
                    entry.close()
                    entry.order?.let { tell(it, entry.fate(MemeFate.NO_AIR)) }
                }
                waiting -= late.toSet()
                current.update { it.copy(dropped = it.dropped + late.size) }
                line.next()
            }
        }
    }

    private companion object {
        const val TAG = "Memes"
        const val REMEMBERED = 500
        val MAX_AGE = 2.minutes
        val MAX_WAITING = 2.minutes
        val MAX_HELD = 60.seconds
    }
}
