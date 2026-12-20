package n7.srtla.abr

import kotlin.math.max

/**
 * Сколько кодеры отдают на самом деле, кбит/с: звук, видео и обвязка вместе.
 *
 * Заданному битрейту верить нельзя: 20.12.2026 кодер при заданных 150 выдавал около трёх мегабит.
 */
public class InputRate {
    private class Mark(val nanos: Long, val bytes: Long)

    private val marks = ArrayDeque<Mark>()

    public var kbps: Int = 0
        private set

    /** @param totalBytes отдано отправителю с начала соединения. */
    public fun onTotal(totalBytes: Long, nowNanos: Long) {
        val last = marks.lastOrNull()
        if (last != null && (totalBytes < last.bytes || nowNanos <= last.nanos)) {
            if (totalBytes >= last.bytes) return
            reset()
        }
        marks.addLast(Mark(nowNanos, totalBytes))
        while (marks.size > 2 && nowNanos - marks[1].nanos >= GOP_NANOS) marks.removeFirst()
        // сцена усложнилась — видно через секунду, а за целый период ключевых кадров поток не скачет вместе с ними
        kbps = max(rate(marks.first()), rate(marks.last { nowNanos - it.nanos >= SHORT_NANOS || it === marks.first() })).toInt()
    }

    public fun reset() {
        marks.clear()
        kbps = 0
    }

    private fun rate(from: Mark): Double {
        val to = marks.last()
        return (to.bytes - from.bytes) * 8_000_000.0 / max(to.nanos - from.nanos, SHORT_NANOS)
    }

    private companion object {
        const val SHORT_NANOS = 950_000_000L
        const val GOP_NANOS = 1_950_000_000L
    }
}
