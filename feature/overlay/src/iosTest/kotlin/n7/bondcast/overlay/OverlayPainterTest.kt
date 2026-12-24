package n7.bondcast.overlay

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Заранее нарисованная картинка попадает в кадр той же стороной вверх. */
class OverlayPainterTest {

    private class Stamp(val picture: OverlayPicture, val alpha: Float) : StreamOverlay {
        override fun draw(frame: OverlayFrame) = frame.canvas.drawPicture(picture, 0f, 0f, 20f, 20f, alpha)
        override fun bounds(size: OverlaySize) = OverlayRect(0f, 0f, 20f, 20f)
    }

    private val picture = overlayPainter().paint(20, 20) { it.fillRect(0f, 0f, 20f, 10f, WHITE) }

    @OptIn(ExperimentalForeignApi::class)
    private fun alphas(alpha: Float): Pair<Int, Int> {
        val layer = OverlayImageRenderer(overlayCompositor().apply { register(Stamp(picture, alpha)) }).render(100, 100)!!
        val bytes = layer.pixels.reinterpret<ByteVar>()
        fun at(y: Int) = bytes[y * layer.rowBytes + 10 * 4 + 3].toInt() and 0xFF
        return at(4) to at(15)
    }

    @Test
    fun `верх остаётся верхом`() = assertEquals(255 to 0, alphas(1f))

    @Test
    fun `полупрозрачная картинка`() {
        val (top, bottom) = alphas(0.5f)
        assertTrue(top in 120..135, "$top")
        assertEquals(0, bottom)
    }
}
