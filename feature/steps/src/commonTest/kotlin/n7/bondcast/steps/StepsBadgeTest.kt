package n7.bondcast.steps

import n7.bondcast.overlay.OverlayPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StepsBadgeTest {

    @Test
    fun sizeIsMeasuredInDesignUnitsOfFrameHeight() {
        // кадр ровно в дизайн-высоту: рамка занимает свои дизайн-пиксели один в один
        assertEquals(StepsBadge.WIDTH / 1920f, StepsBadge.widthFraction(1920f, 1080f))
        assertEquals(StepsBadge.HEIGHT / 1080f, StepsBadge.heightFraction())
    }

    @Test
    fun sizeScalesWithFrameHeightNotWidth() {
        // вдвое меньший кадр — та же доля: рамка ужимается вместе с картинкой
        assertEquals(
            StepsBadge.widthFraction(1920f, 1080f),
            StepsBadge.widthFraction(960f, 540f),
        )
    }

    @Test
    fun degenerateFrameDoesNotDivideByZero() {
        assertEquals(0f, StepsBadge.widthFraction(0f, 1080f))
    }

    @Test
    fun keepsBadgeInsideFrame() {
        val out = StepsBadge.coerce(OverlayPoint(5f, -2f), 1920f, 1080f)
        assertEquals(1f - StepsBadge.widthFraction(1920f, 1080f), out.x)
        assertEquals(0f, out.y)
    }

    @Test
    fun leavesPositionInsideFrameUntouched() {
        val inside = OverlayPoint(0.25f, 0.5f)
        assertEquals(inside, StepsBadge.coerce(inside, 1920f, 1080f))
    }

    @Test
    fun oldDefaultsMoveToTheNewOne() {
        for (old in listOf(OverlayPoint(0.04f, 0.08f), OverlayPoint(0.04f, 0.78f))) {
            assertEquals(OverlayPoint(StepsBadge.DEFAULT_X, StepsBadge.DEFAULT_Y), StepsBadge.migrated(old))
        }
    }

    @Test
    fun `место по умолчанию не под рядом кнопок на стоящем телефоне`() {
        // кадр во всю ширину 360 dp, справа 64 dp занимают кнопки с отступом
        val right = StepsBadge.DEFAULT_X + StepsBadge.widthFraction(1920f, 1080f)
        assertTrue(right * 360 <= 360 - 64, "$right")
    }

    @Test
    fun draggedPositionSurvivesTheDefaultMove() {
        // рамку уже двигали руками — переезд дефолта не должен её трогать
        val moved = OverlayPoint(0.6f, 0.1f)
        assertEquals(moved, StepsBadge.migrated(moved))
    }
}
