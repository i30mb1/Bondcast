package n7.bondcast.steps

import n7.bondcast.overlay.OverlayCanvas
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayLayout
import n7.bondcast.overlay.OverlayPoint
import n7.bondcast.overlay.StreamOverlay
import n7.bondcast.overlay.WHITE
import n7.bondcast.overlay.argb
import kotlin.concurrent.Volatile

/**
 * Рамка со счётчиком шагов, запекаемая в кадр.
 *
 * Рисуется на потоке камеры, а число и позицию меняет UI-поток — отсюда `@Volatile`:
 * кадром позже, чем случился шаг, но без синхронизации на каждом кадре.
 */
public class StepsOverlay : StreamOverlay {

    @Volatile
    public var steps: Int = 0

    @Volatile
    public var position: OverlayPoint = OverlayPoint(StepsBadge.DEFAULT_X, StepsBadge.DEFAULT_Y)

    override fun draw(frame: OverlayFrame) {
        val scale = OverlayLayout.scale(frame.uprightSize.height)
        if (scale <= 0f) return
        val frameWidth = frame.uprightSize.width.toFloat()
        val frameHeight = frame.uprightSize.height.toFloat()
        val safe = StepsBadge.coerce(position, frameWidth, frameHeight)

        val left = frame.uprightLeft + safe.x * frameWidth
        val top = frame.uprightTop + safe.y * frameHeight
        val right = left + StepsBadge.WIDTH * scale
        val bottom = top + StepsBadge.HEIGHT * scale
        val centerY = (top + bottom) / 2f

        val canvas = frame.canvas
        val radius = CORNER * scale
        canvas.fillRoundRect(left, top, right, bottom, radius, BACKGROUND)
        canvas.strokeRoundRect(left, top, right, bottom, radius, BORDER * scale, BORDER_COLOR)

        drawPrints(canvas, left + (GLYPH_MARGIN + GLYPH_LENGTH / 2f) * scale, centerY, GLYPH_LENGTH * scale)

        val text = StepsMath.format(steps)
        val textLeft = left + (GLYPH_MARGIN * 2f + GLYPH_LENGTH) * scale
        val textRight = right - GLYPH_MARGIN * scale
        val size = fittingTextSize(canvas, text, textRight - textLeft, scale)
        // по чернильным границам, а не по ascent/descent: у цифр нет выносных элементов,
        // и центровка по метрикам шрифта заметно сажает число вниз
        val ink = canvas.inkVerticalBounds(text, size, bold = true)
        canvas.drawTextCentered(text, (textLeft + textRight) / 2f, centerY - ink.centerY, size, bold = true, color = WHITE)
    }

    /** Уменьшает кегль, если число переросло рамку (за сутки бывает и шестизначное). */
    private fun fittingTextSize(canvas: OverlayCanvas, text: String, available: Float, scale: Float): Float {
        val preferred = TEXT_SIZE * scale
        val width = canvas.measureText(text, preferred, bold = true)
        return if (width <= available) preferred else preferred * available / width
    }

    private fun drawPrints(canvas: OverlayCanvas, centerX: Float, centerY: Float, length: Float) {
        drawPrint(canvas, centerX - length * 0.20f, centerY + length * 0.12f, length, -PRINT_TILT)
        drawPrint(canvas, centerX + length * 0.20f, centerY - length * 0.12f, length, PRINT_TILT)
    }

    /** Один след: подушка стопы плюс пятка. */
    private fun drawPrint(canvas: OverlayCanvas, centerX: Float, centerY: Float, length: Float, tilt: Float) {
        val restore = canvas.save()
        canvas.rotate(tilt, centerX, centerY)
        canvas.fillOval(
            centerX - length * 0.20f,
            centerY - length * 0.50f,
            centerX + length * 0.20f,
            centerY + length * 0.14f,
            WHITE,
        )
        canvas.fillOval(
            centerX - length * 0.14f,
            centerY + length * 0.24f,
            centerX + length * 0.14f,
            centerY + length * 0.50f,
            WHITE,
        )
        canvas.restoreToCount(restore)
    }

    public companion object {
        private const val CORNER = 18f
        private const val BORDER = 3f
        private const val GLYPH_MARGIN = 18f
        private const val GLYPH_LENGTH = 46f
        private const val TEXT_SIZE = 56f
        private const val PRINT_TILT = 14f
        private val BACKGROUND = argb(150, 0, 0, 0)
        private val BORDER_COLOR = argb(220, 255, 255, 255)
    }
}
