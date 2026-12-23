package n7.bondcast.steps

import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.overlay.overlayCompositor
import platform.Foundation.NSData
import platform.UIKit.UIImagePNGRepresentation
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
        val first = png(steps = 0)
        assertEquals(first, png(steps = 0))
        assertEquals(first, png(steps = 0))
    }

    @Test
    fun `новое число видно на следующем кадре`() {
        val zero = png(steps = 0)
        val walked = png(steps = 4218)
        assertNotEquals(zero, walked)
        assertNotEquals(walked, png(steps = 1234567))
        assertEquals(zero, png(steps = 0))
    }

    private fun png(steps: Int): NSData {
        overlay.steps = steps
        return UIImagePNGRepresentation(renderer.render(1920, 1080)!!.image)!!
    }
}
