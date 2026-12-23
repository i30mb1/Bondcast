package n7.bondcast.steps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import n7.bondcast.overlay.OverlayPoint
import n7.bondcast.overlay.overlayCompositor
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class StepsOverlayChangesTest {

    @Test
    fun `перерисовка просится на новое число и место а в покое молчит`() = runTest(UnconfinedTestDispatcher()) {
        val compositor = overlayCompositor()
        val overlay = StepsOverlay()
        var asked = 0
        compositor.changes.onEach { asked++ }.launchIn(backgroundScope)
        compositor.register(overlay)

        fun askedBy(action: () -> Unit): Boolean {
            val before = asked
            action()
            return asked > before
        }

        assertEquals(true, askedBy { overlay.steps = 5 })
        assertEquals(false, askedBy { overlay.steps = 5 })
        assertEquals(true, askedBy { overlay.position = OverlayPoint(0.5f, 0.5f) })
        assertEquals(true, askedBy { compositor.unregister(overlay) })
        assertEquals(false, askedBy { overlay.steps = 6 })
    }
}
