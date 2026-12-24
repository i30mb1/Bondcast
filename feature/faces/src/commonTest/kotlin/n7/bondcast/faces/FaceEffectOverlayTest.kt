package n7.bondcast.faces

import n7.bondcast.overlay.OverlaySize
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FaceEffectOverlayTest {

    private var time = 1_000_000_000L
    private val tracker = FaceTracker()
    private val overlay = FaceEffectOverlay(tracker) { time }
    private val size = OverlaySize(1920, 1080)

    /** Так зовёт iPhone: сначала границы, а рисовать — только если они не пустые. */
    @Test
    fun effect_goes_on_when_only_bounds_are_asked() {
        overlay.play(FaceEffects.byId("vomit")!!, FaceTarget.MAIN)
        var shown = 0
        repeat(400) {
            tracker.update(listOf(head(960f, 400f, 150f)), time)
            val area = overlay.bounds(size)!!
            if (area.right > area.left) shown++
            time += 33_000_000
        }
        assertTrue(shown > 60, "видно $shown кадров")
        assertFalse(overlay.isPlaying)
    }

    @Test
    fun idle_overlay_takes_no_place() {
        val area = overlay.bounds(size)!!
        assertTrue(area.right <= area.left)
    }
}
