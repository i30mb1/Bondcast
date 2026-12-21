package n7.bondcast.camerax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CameraFrameRateTest {

    // обычный набор камеры Qualcomm: плавающие диапазоны и жёсткие точки
    private val main = listOf(FpsRange(7, 30), FpsRange(15, 30), FpsRange(24, 24), FpsRange(30, 30), FpsRange(15, 24))

    @Test
    fun `жёсткие 24 важнее плавающих до 30`() {
        assertEquals(FpsRange(24, 24), pickFpsRange(24, main))
    }

    @Test
    fun `без жёстких 24 берём потолок 24 а не диапазон до 30`() {
        assertEquals(FpsRange(15, 24), pickFpsRange(24, main - FpsRange(24, 24)))
    }

    @Test
    fun `плавающий до 30 только когда другого нет`() {
        assertEquals(FpsRange(7, 30), pickFpsRange(24, listOf(FpsRange(30, 30), FpsRange(7, 30))))
    }

    @Test
    fun `камера без 24 не получает чужой диапазон`() {
        assertNull(pickFpsRange(24, listOf(FpsRange(30, 30), FpsRange(60, 60))))
    }

    @Test
    fun `PiP просит подобранный диапазон, а без него ровно заданную частоту`() {
        assertEquals(FpsRange(15, 24), pipFpsRange(24, FpsRange(15, 24)))
        assertEquals(FpsRange(24, 24), pipFpsRange(24, null))
        assertNull(pipFpsRange(null, null))
    }

    @Test
    fun `60 для эксперта`() {
        assertEquals(FpsRange(60, 60), pickFpsRange(60, main + FpsRange(60, 60)))
        assertNull(pickFpsRange(60, main))
    }
}
