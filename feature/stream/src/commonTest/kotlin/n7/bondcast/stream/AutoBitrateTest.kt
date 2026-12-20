package n7.bondcast.stream

import n7.bondcast.settings.StreamSettings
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

    @Test
    fun `кодер начинает с малого какой бы потолок ни был`() {
        for (kbps in listOf(4_500, 8_000, 20_000)) assertEquals(1_500, StreamSettings(videoBitrateKbps = kbps).startBitrateKbps)
        assertEquals(900, StreamSettings(videoBitrateKbps = 900).startBitrateKbps)
        assertEquals(3_000, StreamSettings(videoBitrateKbps = 8_000, minVideoBitrateKbps = 3_000).startBitrateKbps)
    }

    @Test
    fun `без автобитрейта и на прямой Twitch кодер сразу работает на заданном`() {
        assertEquals(6_000, StreamSettings(videoBitrateKbps = 6_000, abrEnabled = false).startBitrateKbps)
        assertEquals(4_500, StreamSettings(twitchDirectEnabled = true).startBitrateKbps)
    }
}
