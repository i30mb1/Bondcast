package n7.bondcast.faces

import android.graphics.Bitmap
import n7.bondcast.overlay.BitmapPicture
import n7.bondcast.overlay.OverlayPicture
import java.nio.IntBuffer

internal actual class PixelPicture actual constructor(width: Int, height: Int) {

    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val swapped = IntArray(width * height)
    private val buffer = IntBuffer.wrap(swapped)

    actual val picture: OverlayPicture = BitmapPicture(bitmap)

    actual fun write(pixels: IntArray) {
        // в памяти Bitmap красный и синий стоят наоборот; setPixels переставил бы сам, но заодно домножил бы на альфу второй раз
        for (i in swapped.indices) {
            val p = pixels[i]
            swapped[i] = p and 0xFF00FF00.toInt() or (p and 0xFF shl 16) or (p shr 16 and 0xFF)
        }
        buffer.rewind()
        bitmap.copyPixelsFromBuffer(buffer)
    }
}
