package n7.bondcast.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface

/**
 * [OverlayCanvas] поверх `android.graphics.Canvas`. Кисти переиспользуются: отрисовка идёт
 * на каждый кадр камеры, и выделять объекты там нельзя.
 */
public class AndroidOverlayCanvas : OverlayCanvas {

    /** Холст текущего кадра; меняется на каждом кадре через [wrap]. */
    public lateinit var canvas: Canvas
        private set

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pictureBounds = RectF()
    private val bounds = Rect()
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    public fun wrap(canvas: Canvas): AndroidOverlayCanvas = apply { this.canvas = canvas }

    override fun save(): Int = canvas.save()

    override fun restoreToCount(count: Int): Unit = canvas.restoreToCount(count)

    override fun rotate(degrees: Float, px: Float, py: Float): Unit = canvas.rotate(degrees, px, py)

    override fun scale(sx: Float, sy: Float, px: Float, py: Float): Unit = canvas.scale(sx, sy, px, py)

    override fun fillRect(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        fill.color = color
        canvas.drawRect(left, top, right, bottom, fill)
    }

    override fun fillRoundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int) {
        fill.color = color
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, fill)
    }

    override fun strokeRoundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        strokeWidth: Float,
        color: Int,
    ) {
        stroke.color = color
        stroke.strokeWidth = strokeWidth
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, stroke)
    }

    override fun fillOval(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        fill.color = color
        canvas.drawOval(left, top, right, bottom, fill)
    }

    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = textPaint(sizePx, bold).measureText(text)

    override fun inkVerticalBounds(text: String, sizePx: Float, bold: Boolean): InkBounds {
        textPaint(sizePx, bold).getTextBounds(text, 0, text.length, bounds)
        return InkBounds(bounds.top.toFloat(), bounds.bottom.toFloat())
    }

    override fun drawTextCentered(text: String, centerX: Float, y: Float, sizePx: Float, bold: Boolean, color: Int) {
        val paint = textPaint(sizePx, bold)
        paint.color = color
        canvas.drawText(text, centerX, y, paint)
    }

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float): Unit =
        drawPicture(picture, left, top, right, bottom, alpha = 1f)

    override fun drawPicture(picture: OverlayPicture, left: Float, top: Float, right: Float, bottom: Float, alpha: Float) {
        pictureBounds.set(left, top, right, bottom)
        this.picture.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap((picture as BitmapPicture).bitmap, null, pictureBounds, this.picture)
    }

    private fun textPaint(sizePx: Float, isBold: Boolean): Paint = text.apply {
        textSize = sizePx
        typeface = if (isBold) bold else Typeface.DEFAULT
    }
}
