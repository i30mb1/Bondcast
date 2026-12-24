package n7.bondcast.overlay

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.autoreleasepool

public actual fun overlayPainter(): OverlayPainter = IosOverlayPainter()

/** Рисует в фоновом потоке, а там временные объекты системы сами не отпускаются. */
@OptIn(BetaInteropApi::class)
private class IosOverlayPainter : OverlayPainter {

    override fun measureText(text: String, sizePx: Float, bold: Boolean): Float = autoreleasepool { textWidth(text, sizePx, bold) }

    override fun paint(width: Int, height: Int, draw: (OverlayCanvas) -> Unit): OverlayPicture = autoreleasepool {
        ImagePicture(width, height).also { it.draw(draw) }
    }
}
