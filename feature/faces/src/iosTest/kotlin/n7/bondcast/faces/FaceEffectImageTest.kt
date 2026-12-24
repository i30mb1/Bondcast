package n7.bondcast.faces

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.overlay.overlayCompositor
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** Эффекты на холсте iPhone — тем же путём, каким они попадают в эфир: границы, холст, готовые точки для моста. */
@OptIn(ExperimentalForeignApi::class)
class FaceEffectImageTest {

    @Test
    fun `каждый эффект виден и рвота зелёная`() {
        for (effect in FaceEffects.all) {
            var time = 1_000_000_000L
            val tracker = FaceTracker()
            val overlay = FaceEffectOverlay(tracker) { time }
            val renderer = OverlayImageRenderer(overlayCompositor().apply { register(overlay) })
            overlay.play(effect, FaceTarget.MAIN)
            var painted = 0
            var green = 0
            var frames = 0
            val started = TimeSource.Monotonic.markNow()
            while (overlay.isPlaying) {
                tracker.update(listOf(head(960f, 400f, 150f)), time)
                val layer = renderer.render(1920, 1080)
                if (layer != null && frames % 10 == 0) {
                    val bytes = layer.pixels.reinterpret<ByteVar>()
                    for (y in 0 until layer.height step 8) for (x in 0 until layer.width step 8) {
                        val at = y * layer.rowBytes + x * 4
                        fun channel(i: Int) = bytes[at + i].toInt() and 0xFF
                        // слёзы прозрачные, у них до 184
                        if (channel(3) < 100) continue
                        painted++
                        if (channel(1) > channel(2) && channel(1) > channel(0)) green++
                    }
                }
                time += 33_000_000
                frames++
            }
            println("${effect.id}: ${started.elapsedNow() / frames} на кадр")
            assertTrue(painted > 100, "${effect.id}: закрашено $painted")
            if (effect.id == "vomit") assertTrue(green > painted * .6, "зелёного $green из $painted")
        }
    }
}
