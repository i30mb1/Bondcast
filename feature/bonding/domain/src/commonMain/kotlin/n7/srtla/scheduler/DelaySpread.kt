package n7.srtla.scheduler

import kotlin.math.min

/**
 * Обычный разброс задержки сети: насколько её средняя задержка выше наименьшей. У сотовой это 60–150 мс без
 * всякой очереди, и с одним порогом на всех такая сеть вечно считалась бы забитой.
 *
 * Растущую очередь за разброс не принять: средние берутся за секунду, а привычной считается середина
 * [SECONDS] последних. Очередь должна продержаться восемь секунд, чтобы туда попасть, и [ReserveParams.spreadMaxNanos]
 * не даст ей поднять порог выше потолка.
 */
internal class DelaySpread {
    private val means = LongArray(SECONDS)
    private val sorted = LongArray(SECONDS)
    private var seconds = 0
    private var sum = 0L
    private var count = 0
    private var sinceNanos = 0L
    private var usualNanos = 0L

    fun add(delayNanos: Long, nowNanos: Long) {
        if (count == 0) sinceNanos = nowNanos
        sum += delayNanos
        count++
        if (nowNanos - sinceNanos >= SECOND_NANOS) closeSecond()
    }

    private fun closeSecond() {
        means[seconds++ % SECONDS] = sum / count
        sum = 0L
        count = 0
        val known = min(seconds, SECONDS)
        means.copyInto(sorted, endIndex = known)
        sorted.sort(0, known)
        usualNanos = sorted[(known - 1) / 2]
    }

    /** На сколько обычная задержка выше наименьшей [floorNanos]. Пока сеть знаем меньше двух секунд — 0. */
    fun nanos(floorNanos: Long): Long = if (seconds < 2) 0L else (usualNanos - floorNanos).coerceAtLeast(0L)

    /**
     * То же по самой спокойной секунде: очередь, которая держится, сюда не попадёт, пока не пройдут все [SECONDS].
     * Ей нужно дольше знать сеть: очередь бывает и с первой секунды эфира, тогда спокойных среди двух-трёх нет.
     */
    fun calmNanos(floorNanos: Long): Long = if (seconds < CALM_SECONDS) 0L else (sorted[0] - floorNanos).coerceAtLeast(0L)

    fun reset() {
        seconds = 0
        sum = 0L
        count = 0
    }

    private companion object {
        const val SECONDS = 16
        const val CALM_SECONDS = 8
        const val SECOND_NANOS = 1_000_000_000L
    }
}
