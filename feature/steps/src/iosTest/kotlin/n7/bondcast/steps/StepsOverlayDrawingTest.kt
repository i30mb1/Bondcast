package n7.bondcast.steps

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.overlay.overlayCompositor
import platform.posix.unsetenv
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Слой оверлея рисуется дважды в секунду в один и тот же буфер — число должно быть на каждом кадре, а не только на первом. */
class StepsOverlayDrawingTest {

    private val overlay = StepsOverlay()
    private val renderer = OverlayImageRenderer(overlayCompositor().apply { register(overlay) })

    // симулятор iOS 27.2 роняет консольный процесс на первой же надписи, если переменная задана
    @BeforeTest
    fun keepSimulatorAlive() {
        unsetenv("SIMULATOR_MEMORY_WARNINGS")
    }

    @Test
    fun `число не пропадает со второго кадра`() {
        val first = drawn(steps = 0)
        assertEquals(first, drawn(steps = 0))
        assertEquals(first, drawn(steps = 0))
    }

    @Test
    fun `новое число видно на следующем кадре`() {
        val zero = drawn(steps = 0)
        val walked = drawn(steps = 4218)
        assertNotEquals(zero, walked)
        assertNotEquals(walked, drawn(steps = 1234567))
        assertEquals(zero, drawn(steps = 0))
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun drawn(steps: Int): List<Byte> {
        overlay.steps = steps
        val layer = renderer.render(1920, 1080)!!
        return layer.pixels.reinterpret<ByteVar>().readBytes(layer.rowBytes * layer.height).asList()
    }
}
