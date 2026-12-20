package n7.srtla.abr

/**
 * Обычный RTT соединения, чтобы [SendPace] отличал длинный путь от очереди: наименьший за последние секунды.
 *
 * Наименьший за весь эфир не годится. Вышли из дома, Wi-Fi с RTT 5–15 мс остался позади, а соединение то же самое: любая
 * сотовая казалась бы забитой, темп не поднимался бы, и битрейт минутами стоял бы на дне при свободной сети.
 * То же делала бы заготовка libsrt: до ответа далёкого сервера она показывает 100 мс.
 */
internal class RttNorm {
    private class Seen(val nanos: Long, val rttMs: Int)

    private val seen = ArrayDeque<Seen>()

    /** 0 — ещё не измерен. */
    val ms: Int get() = seen.firstOrNull()?.rttMs ?: 0

    fun onRtt(rttMs: Int, nowNanos: Long) {
        if (rttMs <= 0) return
        // кто старше и не меньше нового, наименьшим уже не станет — поэтому наименьший всегда первый
        while (seen.isNotEmpty() && seen.last().rttMs >= rttMs) seen.removeLast()
        seen.addLast(Seen(nowNanos, rttMs))
        while (nowNanos - seen.first().nanos > WINDOW_NANOS) seen.removeFirst()
    }

    fun reset() {
        seen.clear()
    }

    private companion object {
        /** Заминки сотовой короче и нормой стать не успевают. */
        const val WINDOW_NANOS = 10_000_000_000L
    }
}
