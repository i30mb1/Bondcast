package n7.srtla.scheduler

/**
 * Сколько байт линк ещё не довёз и с какой скоростью везёт. Считаем байты, а не пакеты: пакет звука втрое
 * короче видео, и по числу пакетов очередь из видео казалась бы вдвое быстрее, чем есть.
 */
internal class LinkBacklog(logSize: Int) {
    /** Сколько всего отправлено к концу пакета — по месту в журнале линка. */
    private val sentUpTo = LongArray(logSize)
    private var sentBytes = 0L
    private var confirmedBytes = 0L

    private val markNanos = LongArray(MARKS)
    private val markBytes = LongArray(MARKS)
    private var marks = 0

    fun onSent(logIdx: Int, bytes: Int) {
        sentBytes += bytes
        sentUpTo[logIdx] = sentBytes
    }

    /** Номер ушёл второй раз: места в журнале у него нет, но сеть его тоже везёт. */
    fun onRepeat(bytes: Int) {
        sentBytes += bytes
    }

    fun onConfirmed(logIdx: Int, nowNanos: Long) {
        if (sentUpTo[logIdx] <= confirmedBytes) return
        confirmedBytes = sentUpTo[logIdx]
        markNanos[marks % MARKS] = nowNanos
        markBytes[marks % MARKS] = confirmedBytes
        marks++
    }

    /** За сколько линк довезёт всё, что у него есть. Верно, пока он загружен. 0 — скорость не известна. */
    fun drainNanos(nowNanos: Long): Long {
        if (marks < 2) return 0L
        // сеть замерла и поехала: среднее вместе с остановкой занизило бы скорость, поэтому смотрим ещё на самый конец
        val nanosPerByte = minOf(pace(WINDOW_NANOS, 2), pace(BURST_NANOS, BURST_MARKS))
        if (nanosPerByte == Double.MAX_VALUE) return 0L
        // молчание после последнего подтверждения уже съело часть очереди — или линк замер, это видно по опозданию
        val waiting = (sentBytes - confirmedBytes) * nanosPerByte
        return (waiting - silentNanos(nowNanos)).toLong().coerceAtLeast(0L)
    }

    /** Подтверждения идут прямо сейчас: [drainNanos] знает об очереди больше, чем опоздание последнего пакета. */
    fun flowing(nowNanos: Long): Boolean = marks > 1 && silentNanos(nowNanos) < FRESH_NANOS

    private fun silentNanos(nowNanos: Long) = nowNanos - markNanos[(marks - 1) % MARKS]

    /** Сколько времени уходит на байт, по отрезку не короче [window] и не меньше чем из [atLeast] подтверждений. */
    private fun pace(window: Long, atLeast: Int): Double {
        val last = marks - 1
        var from = last
        while (from > 0 && from > marks - MARKS && (markNanos[last % MARKS] - markNanos[from % MARKS] < window || last - from + 1 < atLeast)) from--
        val nanos = markNanos[last % MARKS] - markNanos[from % MARKS]
        val bytes = markBytes[last % MARKS] - markBytes[from % MARKS]
        return if (nanos <= 0L || bytes <= 0L) Double.MAX_VALUE else nanos.toDouble() / bytes
    }

    fun reset() {
        confirmedBytes = sentBytes
        marks = 0
    }

    private companion object {
        const val MARKS = 64
        const val WINDOW_NANOS = 500_000_000L
        const val BURST_NANOS = 100_000_000L
        const val BURST_MARKS = 4
        const val FRESH_NANOS = 250_000_000L
    }
}
