package n7.bondcast.stream

import kotlin.math.max
import kotlin.math.min

/** Микрофон снял [frames] отсчётов с начала записи к моменту [nanos] по часам [System.nanoTime]. */
internal data class SoundMark(val frames: Long, val nanos: Long)

/**
 * Когда прозвучал первый отсчёт куска звука. Один на запись: счёт отсчётов идёт от её начала.
 *
 * Система говорит, когда снят самый свежий отсчёт, и StreamPack ставит это время всему куску. А перед свежим отсчётом лежит сам
 * кусок и всё, что ещё не прочитали, поэтому звук шёл позже картинки. К тому же кодер AAC Android не даёт времени отступать
 * и держится за самую позднюю метку: одна опоздавшая сдвигает звук до конца эфира. Поэтому верим не последнему ответу
 * системы, а самому раннему за [WINDOW] кусков: опоздать ответ может, поспешить нет.
 */
internal class SoundClock(private val sampleRate: Int) {
    /** Начало записи по каждому из последних ответов. Окно, а не минимум за всё время: часы микрофона чуть спешат или отстают. */
    private val starts = LongArray(WINDOW) { Long.MAX_VALUE }
    private var next = 0
    private var read = 0L
    private var lastUs = Long.MIN_VALUE

    /**
     * Прочитали ещё [frames] отсчётов, сейчас [nowNanos]. [mark] — ответ системы; null — она не ответила, и тогда, как и
     * в StreamPack, остаются часы: кусок закончился не позже этого мгновения.
     *
     * @return время первого отсчёта куска в микросекундах, всегда больше прошлого.
     */
    fun next(frames: Int, mark: SoundMark?, nowNanos: Long): Long {
        val byClock = nowNanos - nanos(read + frames)
        val byMark = mark?.let { it.nanos - nanos(it.frames) }?.takeIf { byClock - it < TOO_OLD_NANOS }
        starts[next] = min(byClock, byMark ?: byClock)
        next = (next + 1) % WINDOW
        val us = (starts.min() + nanos(read)) / 1_000
        read += frames
        lastUs = max(us, lastUs + 1)
        return lastUs
    }

    private fun nanos(frames: Long): Long = frames * 1_000_000_000 / sampleRate

    private companion object {
        /** Секунда звука на 44,1 кГц: ответ опаздывает на миг, а потерянные отсчёты сдвигают время навсегда. */
        const val WINDOW = 43

        /** Столько звук в очереди не лежит: у системы свой счёт отсчётов, и её ответ не годится. */
        const val TOO_OLD_NANOS = 1_000_000_000L
    }
}
