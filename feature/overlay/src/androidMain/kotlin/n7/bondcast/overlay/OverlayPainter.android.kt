package n7.bondcast.overlay

import android.graphics.Bitmap
import android.graphics.Canvas

public actual fun overlayPainter(): OverlayPainter = AndroidOverlayPainter()

private class AndroidOverlayPainter : OverlayPainter {

    private val canvas = AndroidOverlayCanvas()

    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = canvas.measureText(text, sizePx, bold)

    override fun paint(width: Int, height: Int, draw: (OverlayCanvas) -> Unit): OverlayPicture {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(canvas.wrap(Canvas(bitmap)))
        return BitmapPicture(bitmap)
    }
}
