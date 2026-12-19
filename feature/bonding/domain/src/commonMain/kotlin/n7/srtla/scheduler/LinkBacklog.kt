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
        val last = marks - 1
        var from = last
        while (from > 0 && from > marks - MARKS && markNanos[last % MARKS] - markNanos[from % MARKS] < WINDOW_NANOS) from--
        val nanos = markNanos[last % MARKS] - markNanos[from % MARKS]
        val bytes = markBytes[last % MARKS] - markBytes[from % MARKS]
        if (nanos <= 0L || bytes <= 0L) return 0L
        // молчание после последнего подтверждения уже съело часть очереди — или линк замер, это видно по опозданию
        val waiting = (sentBytes - confirmedBytes) * (nanos.toDouble() / bytes)
        return (waiting - (nowNanos - markNanos[last % MARKS])).toLong().coerceAtLeast(0L)
    }

    fun reset() {
        confirmedBytes = sentBytes
        marks = 0
    }

    private companion object {
        const val MARKS = 64
        const val WINDOW_NANOS = 500_000_000L
    }
}
