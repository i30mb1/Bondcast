package n7.srtla.scheduler

import kotlin.math.max

/** Пакеты в секунду: за последнюю целую секунду и наибольшее за 10–20 с. */
internal class FlowMeter {
    private var count = 0
    private var sinceNanos = 0L
    private var last = 0.0
    private var top = 0.0
    private var previousTop = 0.0
    private var topSinceNanos = 0L

    fun add(packets: Int, nowNanos: Long) {
        roll(nowNanos)
        count += packets
    }

    fun perSecond(nowNanos: Long): Double {
        roll(nowNanos)
        return last
    }

    /** Сколько линк уже проносил: это его доказанная скорость, хоть сейчас поток и меньше. */
    fun proven(nowNanos: Long): Double {
        roll(nowNanos)
        return max(top, previousTop)
    }

    fun reset() {
        count = 0
        sinceNanos = 0L
        last = 0.0
        top = 0.0
        previousTop = 0.0
        topSinceNanos = 0L
    }

    private fun roll(nowNanos: Long) {
        if (sinceNanos == 0L) {
            sinceNanos = nowNanos
            topSinceNanos = nowNanos
        }
        val elapsed = nowNanos - sinceNanos
        if (elapsed < WINDOW_NANOS) return
        last = count * 1e9 / elapsed
        count = 0
        sinceNanos = nowNanos
        if (nowNanos - topSinceNanos > TOP_NANOS) {
            previousTop = top
            top = 0.0
            topSinceNanos = nowNanos
        }
        top = max(top, last)
    }

    private companion object {
        const val WINDOW_NANOS = 1_000_000_000L
        const val TOP_NANOS = 10_000_000_000L
    }
}
