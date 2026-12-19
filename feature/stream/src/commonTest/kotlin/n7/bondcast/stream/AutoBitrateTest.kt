package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

class AutoBitrateTest {

    @Test
    fun `нетронутый минимум на слабой сети уступает`() {
        val config = abrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000)
        assertEquals(800, config.minKbps)
        assertEquals(150, config.floorKbps)
    }

    @Test
    fun `минимум заданный человеком твёрдый`() {
        for (kbps in listOf(300, 700, 900, 2_000)) {
            assertEquals(kbps, abrConfig(minKbps = kbps, maxKbps = 4_500, latencyMs = 1_000).floorKbps)
        }
    }

    @Test
    fun `минимум не выше максимума`() {
        val config = abrConfig(minKbps = 2_000, maxKbps = 1_000, latencyMs = 1_000)
        assertEquals(1_000, config.minKbps)
        assertEquals(1_000, config.floorKbps)
    }
}
