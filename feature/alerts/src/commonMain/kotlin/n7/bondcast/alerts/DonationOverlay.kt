package n7.bondcast.alerts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayPicture
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.StreamOverlay
import kotlin.math.roundToInt
import kotlin.time.TimeMark

/**
 * Карточка в кадре: внизу по центру. Нарисована заранее, а на потоке камеры только накладывается.
 *
 * @param shortSide для какой короткой стороны кадра нарисована [picture]. @param start начало показа, от него и остальные времена.
 * @param shownMs когда появилась. @param endMs когда ей исчезнуть; null — ещё не известно, и она просто стоит.
 */
internal class DonationOverlay(
    private val picture: OverlayPicture,
    private val shortSide: Int,
    private val start: TimeMark,
    private val shownMs: Long,
    private val endMs: StateFlow<Long?>,
) : StreamOverlay {

    override val changes: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            val now = nowMs()
            val end = endMs.value
            if (end != null && now >= end) break
            // двигается она только в начале и в конце, а между ними перерисовывать нечего
            val waitMs = when {
                now < shownMs + FADE_MS -> FRAME_MS
                end == null -> Long.MAX_VALUE
                now < end - FADE_MS -> end - FADE_MS - now
                else -> minOf(FRAME_MS, end - now)
            }
            withTimeoutOrNull(waitMs) { endMs.first { it != end } }
        }
    }

    override fun draw(frame: OverlayFrame) {
        val shown = shownPart()
        if (shown <= 0f) return
        val size = frame.uprightSize
        val scale = scaleFor(size)
        val width = picture.width * scale
        val height = picture.height * scale
        // по целым пикселям: иначе буквы мылит
        val left = frame.uprightLeft + ((size.width - width) / 2).roundToInt()
        val top = frame.uprightTop + (restTop(size, height) + rise(scale) * (1 - shown)).roundToInt()
        frame.canvas.drawPicture(picture, left, top, left + width, top + height, shown)
    }

    /** Вместе с дорогой, которую карточка проходит, появляясь: слой на iPhone не меняет размер на ходу. */
    override fun bounds(size: OverlaySize): OverlayRect {
        val scale = scaleFor(size)
        val width = picture.width * scale
        val height = picture.height * scale
        val left = (size.width - width) / 2
        val top = restTop(size, height)
        return OverlayRect(left, top, left + width, top + height + rise(scale)).inflate(1f)
    }

    private fun nowMs(): Long = start.elapsedNow().inWholeMilliseconds

    /** 0 — ещё или уже не видно, 1 — на месте. */
    private fun shownPart(): Float {
        val now = nowMs()
        val left = endMs.value?.let { it - now } ?: FADE_MS
        val part = (minOf(now - shownMs, left) / FADE_MS.toFloat()).coerceIn(0f, 1f)
        return part * (2 - part)
    }

    private fun scaleFor(size: OverlaySize): Float = minOf(size.width, size.height) / shortSide.toFloat()

    private fun restTop(size: OverlaySize, height: Float): Float = size.height * (1 - BOTTOM_MARGIN) - height

    private fun rise(scale: Float): Float = shortSide * scale * RISE

    private companion object {
        const val FADE_MS = 280L
        const val FRAME_MS = 33L

        /** Ниже у зрителя кнопки плеера. */
        const val BOTTOM_MARGIN = 0.08f
        const val RISE = 0.03f
    }
}
