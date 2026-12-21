package n7.bondcast.stream

import kotlin.math.roundToInt

/**
 * Сколько кадров видео в секунду уходит на самом деле.
 *
 * Заданной частоте верить нельзя: кодер выдаёт столько кадров, сколько дала камера, а в данных об эфире стоит заданная.
 * Прогулка 20.12.2026 шла на 30 к/с при «fps 24» в `meta`, и узнали это только по записи.
 */
public class FrameRate {
    private var fromFrames = -1L
    private var fromNanos = 0L

    /** null — ещё не насчитали. */
    public var fps: Int? = null
        private set

    /** @param totalFrames кадров видео с начала работы кодера. */
    public fun onTotal(totalFrames: Long, nowNanos: Long) {
        if (fromFrames < 0 || totalFrames < fromFrames || nowNanos < fromNanos) {
            fromFrames = totalFrames
            fromNanos = nowNanos
            return
        }
        val nanos = nowNanos - fromNanos
        // за две секунды граница окна сдвигает счёт не больше чем на полкадра: 24 и 30 не спутать
        if (nanos < WINDOW_NANOS) return
        fps = ((totalFrames - fromFrames) * 1_000_000_000.0 / nanos).roundToInt()
        fromFrames = totalFrames
        fromNanos = nowNanos
    }

    public fun reset() {
        fromFrames = -1L
        fps = null
    }

    private companion object {
        const val WINDOW_NANOS = 1_950_000_000L
    }
}
