package n7.bondcast.memes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import n7.bondcast.overlay.BitmapPicture
import n7.bondcast.overlay.OverlayPicture

/** Зовут из одного потока. */
internal class AndroidPictureDecoder : PictureDecoder {

    private val options = BitmapFactory.Options().apply {
        inMutable = true
        inScaled = false
        inSampleSize = 1
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }

    override fun blank(width: Int, height: Int): OverlayPicture =
        BitmapPicture(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))

    override fun decode(bytes: ByteArray, length: Int, into: OverlayPicture): Boolean {
        val bitmap = (into as BitmapPicture).bitmap
        val width = into.width
        val height = into.height
        // память только наша: кадр крупнее обещанного не распакуется, а не съест всю память телефона
        options.inBitmap = bitmap
        val isDecoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, length, options) === bitmap
        } catch (_: IllegalArgumentException) {
            false
        }
        if (isDecoded && options.outWidth == width && options.outHeight == height) return true
        // кадр поменьше мог сменить картинке размер
        if (bitmap.width != width || bitmap.height != height) bitmap.reconfigure(width, height, Bitmap.Config.ARGB_8888)
        return false
    }
}
