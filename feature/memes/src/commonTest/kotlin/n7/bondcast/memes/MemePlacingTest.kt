package n7.bondcast.memes

import n7.bondcast.overlay.OverlaySize
import n7.bondcast.settings.MemePlace
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemePlacingTest {

    private val frame = OverlaySize(1920, 1080)
    private val shapes = listOf(OverlaySize(480, 480), OverlaySize(640, 360), OverlaySize(200, 640), OverlaySize(640, 80), OverlaySize(1, 1))

    @Test
    fun `мем любой формы не выходит за край`() {
        for (shape in shapes) for (x in listOf(0f, 0.3f, 1f)) for (y in listOf(0f, 1f)) for (size in listOf(MemePlace.MIN_SIZE, 0.45f, 1f)) {
            val rect = MemePlace(x, y, size).rect(shape, frame)
            assertTrue(rect.left > -0.1f && rect.top > -0.1f && rect.right < 1920.1f && rect.bottom < 1080.1f, "$shape $x $y $size: $rect")
            assertTrue(abs((rect.right - rect.left) / (rect.bottom - rect.top) - shape.width.toFloat() / shape.height) < 0.01f, "$shape искажён")
        }
    }

    @Test
    fun `середина под пальцем там же где отпустили`() {
        for (shape in shapes) {
            val rect = memePlaceAt(1000f, 500f, 0.3f, shape, frame).rect(shape, frame)
            assertTrue(abs((rect.left + rect.right) / 2 - 1000f) < 0.1f && abs((rect.top + rect.bottom) / 2 - 500f) < 0.1f, "$shape: $rect")
        }
    }

    @Test
    fun `у края останавливается а во весь кадр встаёт посередине`() {
        assertEquals(MemePlace(0f, 1f, 0.45f), memePlaceAt(-300f, 5000f, 0.45f, shapes[0], frame))
        assertEquals(MemePlace.FULL, memePlaceAt(100f, 100f, 3f, OverlaySize(640, 360), frame))
        assertEquals(MemePlace.MIN_SIZE, memePlaceAt(100f, 100f, 0f, shapes[0], frame).size)
    }

    @Test
    fun `дальше предела картинка не растёт а до него растёт`() {
        for (shape in shapes) {
            val most = largestMeme(shape, frame)
            fun width(size: Float) = MemePlace(size = size).rect(shape, frame).let { it.right - it.left }
            assertTrue(abs(width(most) - width(1f)) < 0.1f, "$shape растёт и после $most")
            assertTrue(width(most * 0.95f) < width(most) - 0.01f, "$shape упёрся раньше $most")
        }
    }
}
