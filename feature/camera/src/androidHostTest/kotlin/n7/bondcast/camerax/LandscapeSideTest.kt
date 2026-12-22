package n7.bondcast.camerax

import android.view.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LandscapeSideTest {

    @Test
    fun `телефон горизонтально любым боком`() {
        assertEquals(Surface.ROTATION_90, landscapeOf(Surface.ROTATION_90, naturalPortrait = true, last = Surface.ROTATION_270))
        assertEquals(Surface.ROTATION_270, landscapeOf(Surface.ROTATION_270, naturalPortrait = true, last = Surface.ROTATION_90))
    }

    @Test
    fun `вертикальный экран кадр не трогает`() {
        for (display in listOf(Surface.ROTATION_0, Surface.ROTATION_180)) {
            assertEquals(Surface.ROTATION_270, landscapeOf(display, naturalPortrait = true, last = Surface.ROTATION_270))
            assertEquals(Surface.ROTATION_90, landscapeOf(display, naturalPortrait = true, last = null))
        }
    }

    @Test
    fun `у планшета горизонталь это 0 и 180`() {
        assertEquals(Surface.ROTATION_180, landscapeOf(Surface.ROTATION_180, naturalPortrait = false, last = Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_0, landscapeOf(Surface.ROTATION_90, naturalPortrait = false, last = Surface.ROTATION_0))
    }

    @Test
    fun `складной сменил натуральную сторону и старый поворот не годится`() {
        assertEquals(Surface.ROTATION_0, landscapeOf(Surface.ROTATION_90, naturalPortrait = false, last = Surface.ROTATION_270))
    }

    @Test
    fun `погашенный экран молчит и бок остаётся прежним`() {
        assertEquals(Surface.ROTATION_270, landscapeOf(null, naturalPortrait = true, last = Surface.ROTATION_270))
    }

    @Test
    fun `датчик подсказывает бок когда экран молчит`() {
        assertEquals(Surface.ROTATION_90, heldRotation(270))
        assertEquals(Surface.ROTATION_270, heldRotation(90))
        assertEquals(Surface.ROTATION_0, heldRotation(350))
        assertEquals(Surface.ROTATION_180, heldRotation(180))
    }

    @Test
    fun `плашмя и наискосок бок не меняют`() {
        for (orientation in listOf(-1, 45, 135, 225, 315)) assertNull(heldRotation(orientation))
    }

    @Test
    fun `раскрытый складной это не переворот`() {
        assertNull(flipDegrees(bound = Surface.ROTATION_90, now = Surface.ROTATION_0))
        assertNull(flipDegrees(bound = Surface.ROTATION_0, now = Surface.ROTATION_270))
    }

    @Test
    fun `кадр переворачивается только относительно собранной камеры`() {
        assertEquals(0, flipDegrees(bound = Surface.ROTATION_270, now = Surface.ROTATION_270))
        assertEquals(180, flipDegrees(bound = Surface.ROTATION_90, now = Surface.ROTATION_270))
        assertEquals(180, flipDegrees(bound = Surface.ROTATION_270, now = Surface.ROTATION_90))
    }
}
