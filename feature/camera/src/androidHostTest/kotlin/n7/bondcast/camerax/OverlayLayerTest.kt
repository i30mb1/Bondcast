package n7.bondcast.camerax

import kotlin.test.Test
import kotlin.test.assertEquals

class OverlayLayerTest {

    private val layer = OverlayLayer()

    private fun frames(vararg hasOverlays: Boolean) = hasOverlays.map(layer::needsRedraw)

    @Test
    fun `пустой слой не трогаем`() {
        assertEquals(listOf(false, false, false), frames(false, false, false))
    }

    @Test
    fun `с оверлеем рисуем каждый кадр`() {
        assertEquals(listOf(true, true, true), frames(true, true, true))
    }

    @Test
    fun `убранный оверлей стираем один раз`() {
        assertEquals(listOf(true, true, false, false), frames(true, false, false, false))
    }
}
