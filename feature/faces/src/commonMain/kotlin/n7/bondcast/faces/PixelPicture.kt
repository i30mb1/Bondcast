package n7.bondcast.faces

import n7.bondcast.overlay.OverlayPicture

/** Картинка из посчитанных пикселей: ARGB с предумноженной альфой. Пишет и рисует один поток. */
internal expect class PixelPicture(width: Int, height: Int) {
    val picture: OverlayPicture
    fun write(pixels: IntArray)
}
