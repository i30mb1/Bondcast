package n7.bondcast.camerax

import android.view.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeldSideTest {
    private val held = HeldSide()

    private fun hold(side: Int?, atMs: Long, untilMs: Long = atMs + HeldSide.STEADY_MS) {
        held.see(side, atMs)
        held.settle(untilMs)
    }

    /** 22.12.2026 22:03:45: экран поверх блокировки встал боком 1, а телефон держали боком 3. */
    @Test
    fun `экран поверх блокировки встал не тем боком и кадр слушает датчик`() {
        hold(RIGHT, atMs = 0)
        assertEquals(RIGHT, held.with(display = LEFT))
    }

    @Test
    fun `перевернули поверх блокировки а экран не повернулся`() {
        hold(LEFT, atMs = 0)
        assertTrue(held.see(RIGHT, 5_000))
        assertEquals(LEFT, held.with(display = LEFT))
        held.settle(6_000)
        assertEquals(RIGHT, held.with(display = LEFT))
    }

    @Test
    fun `взмах телефоном кадр не переворачивает`() {
        hold(LEFT, atMs = 0)
        held.see(RIGHT, 5_000)
        held.see(LEFT, 5_400)
        held.settle(6_000)
        assertEquals(LEFT, held.with(display = LEFT))
        held.settle(6_400)
        assertEquals(LEFT, held.with(display = LEFT))
    }

    @Test
    fun `экран повернулся вместе с телефоном и ждать незачем`() {
        hold(LEFT, atMs = 0)
        held.see(RIGHT, 5_000)
        assertEquals(RIGHT, held.with(display = RIGHT))
    }

    /** 23.12.2026 17:37:29: телефон наклонили раньше, чем датчик продержался секунду, и кадр прыгнул вверх ногами. */
    @Test
    fun `экран и датчик сошлись и наклон бок уже не меняет`() {
        hold(LEFT, atMs = 0)
        held.see(RIGHT, 5_000)
        held.with(display = RIGHT)
        held.see(null, 5_400)
        held.settle(6_000)
        assertEquals(RIGHT, held.with(display = RIGHT))
    }

    @Test
    fun `датчик мигнул в сторону застрявшего экрана и через секунду поправился`() {
        hold(RIGHT, atMs = 0)
        held.see(LEFT, 5_000)
        assertEquals(LEFT, held.with(display = LEFT))
        assertTrue(held.see(RIGHT, 5_300))
        held.settle(6_300)
        assertEquals(RIGHT, held.with(display = LEFT))
    }

    @Test
    fun `вертикально и плашмя остаётся прежний бок`() {
        hold(RIGHT, atMs = 0)
        assertFalse(held.see(null, 5_000))
        held.settle(6_000)
        assertEquals(RIGHT, held.with(display = null))
        assertEquals(RIGHT, held.with(display = LEFT))
    }

    @Test
    fun `пока датчик молчит верим экрану`() {
        assertEquals(LEFT, held.with(display = LEFT))
        assertNull(held.with(display = null))
    }

    private companion object {
        const val LEFT = Surface.ROTATION_90
        const val RIGHT = Surface.ROTATION_270
    }
}
