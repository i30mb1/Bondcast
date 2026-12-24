package n7.bondcast.obs

import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Скорость, с которой OBS отдаёт эфир: по приросту байт между двумя ответами. */
internal class StreamSpeed {

    private var bytes = 0L
    private var at: TimeMark? = null

    /** кбит/с; null — сравнивать не с чем. */
    fun next(active: Boolean, total: Long, time: TimeSource): Int? {
        val ms = at?.elapsedNow()?.inWholeMilliseconds ?: 0
        // байты * 8 / мс = кбит/с
        val kbps = if (active && ms > 0) ((total - bytes) * 8 / ms).toInt().coerceAtLeast(0) else null
        bytes = total
        at = if (active) time.markNow() else null
        return kbps
    }
}
