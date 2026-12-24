package n7.bondcast.memes

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.overlay.OverlayPicture
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.StreamOverlay
import n7.bondcast.overlay.overlayCompositor
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Кадр мема от WebP до слоя, который уходит в эфир. */
@OptIn(ExperimentalForeignApi::class)
class IosPictureDecoderTest {

    private val decoder = IosPictureDecoder()

    /** 8×4: верх красный, низ розовый (красный с синим), правая половина прозрачная. */
    private val webp = Base64.decode("UklGRiYAAABXRUJQVlA4TBkAAAAvB8AAEBcQ8z//8x+oIBBIklxy4oj+R7IBAA==")

    @Test
    fun `картинка в эфире не перевёрнута и прозрачна где надо`() {
        val picture = decoder.blank(8, 4)
        assertTrue(decoder.decode(webp, webp.size, picture))
        assertPicture(picture)
    }

    @Test
    fun `в ту же картинку распаковывается следующий кадр`() {
        val picture = decoder.blank(8, 4)
        repeat(3) { assertTrue(decoder.decode(webp, webp.size, picture)) }
        assertPicture(picture)
    }

    @Test
    fun `битый и чужого размера кадр не принимается`() {
        assertFalse(decoder.decode(ByteArray(40) { 7 }, 40, decoder.blank(8, 4)))
        assertFalse(decoder.decode(webp, 0, decoder.blank(8, 4)))
        assertFalse(decoder.decode(webp, webp.size, decoder.blank(16, 4)))
    }

    private fun assertPicture(picture: OverlayPicture) {
        // в кадре 32×32 картинка лежит один к одному с точки (4, 2)
        val overlay = object : StreamOverlay {
            override fun draw(frame: OverlayFrame) = frame.canvas.drawPicture(picture, 4f, 2f, 12f, 6f)
            override fun bounds(size: OverlaySize) = OverlayRect(4f, 2f, 12f, 6f)
        }
        val layer = OverlayImageRenderer(overlayCompositor().apply { register(overlay) }).render(32, 32)!!
        assertEquals(listOf(4, 2, 8, 4), listOf(layer.left, layer.top, layer.width, layer.height))
        val bytes = layer.pixels.reinterpret<ByteVar>().readBytes(layer.rowBytes * layer.height)
        fun bgra(x: Int, y: Int) = List(4) { bytes[y * layer.rowBytes + x * 4 + it].toUByte().toInt() }
        assertEquals(listOf(0, 0, 255, 255), bgra(1, 0))
        assertEquals(listOf(255, 0, 255, 255), bgra(1, 3))
        assertEquals(listOf(0, 0, 0, 0), bgra(6, 0))
        assertEquals(listOf(0, 0, 0, 0), bgra(6, 3))
    }
}
