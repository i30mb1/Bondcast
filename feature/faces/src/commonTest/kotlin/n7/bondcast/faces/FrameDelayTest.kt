package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameDelayTest {

    private val delay = FrameDelay()

    @Test
    fun nothing_is_held_without_an_effect() {
        repeat(5) { assertEquals(0, delay.next()) }
    }

    @Test
    fun picture_never_goes_back_or_jumps_far() {
        repeat(8) { delay.notice(3) }
        delay.hold()
        val shown = (0 until 40).map { i ->
            if (i == 20) delay.letGo()
            i - delay.next()
        }
        val steps = shown.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it in 0..2 }, "шаги $steps")
        assertTrue(steps.zipWithNext().none { (a, b) -> a != 1 && b != 1 }, "подряд $steps")
        assertEquals(15, shown[19])
        assertEquals(39, shown.last())
    }

    @Test
    fun holds_one_frame_longer_than_the_model_usually_needs() {
        listOf(1, 2, 2, 2, 9, 2, 1, 2).forEach(delay::notice)
        delay.hold()
        repeat(10) { delay.next() }
        assertEquals(3, delay.lag)
    }

    @Test
    fun slow_model_does_not_stop_the_air() {
        repeat(8) { delay.notice(12) }
        delay.hold()
        repeat(20) { delay.next() }
        assertEquals(FrameDelay.MOST, delay.lag)
    }
}
