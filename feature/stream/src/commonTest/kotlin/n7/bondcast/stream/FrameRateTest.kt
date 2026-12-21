package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrameRateTest {
    private val rate = FrameRate()
    private var frames = 0L
    private var nanos = 1_000L

    /** Опрос пять раз в секунду, как у контроллера эфира; кадры приходят ровно с частотой камеры. */
    private fun run(fps: Int, seconds: Int) = repeat(seconds * 5) {
        nanos += 200_000_000L
        frames = nanos * fps / 1_000_000_000L
        rate.onTotal(frames, nanos)
    }

    @Test
    fun `отличает 24 от 30`() {
        run(24, 6)
        assertEquals(24, rate.fps)
        run(30, 6)
        assertEquals(30, rate.fps)
    }

    @Test
    fun `первая секунда без числа`() {
        run(24, 1)
        assertNull(rate.fps)
    }

    @Test
    fun `замершая картинка видна как восемь кадров`() {
        run(8, 6)
        assertEquals(8, rate.fps)
    }

    @Test
    fun `новый кодер начинает счёт заново`() {
        run(30, 6)
        frames = 0
        nanos += 200_000_000L
        rate.onTotal(0, nanos)
        repeat(10) {
            nanos += 200_000_000L
            frames += if (it % 5 == 4) 4 else 5
            rate.onTotal(frames, nanos)
        }
        assertEquals(24, rate.fps)
    }
}
