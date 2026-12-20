package n7.srtla

import n7.srtla.abr.QUALITY_EXTRA_MAX
import n7.srtla.abr.encoderAskKbps
import kotlin.test.Test
import kotlin.test.assertEquals

class EncoderAskTest {
    @Test
    fun `без надбавки просим ровно столько сколько решил автобитрейт`() {
        for (kbps in listOf(150, 500, 1_500, 2_500, 4_500, 8_000)) assertEquals(kbps, encoderAskKbps(kbps, qualityExtra = 0.0))
    }

    @Test
    fun `на хорошей сети просим с запасом на качество`() {
        assertEquals(5_850, encoderAskKbps(4_500, QUALITY_EXTRA_MAX))
        assertEquals(4_950, encoderAskKbps(4_500, qualityExtra = 0.1))
    }

    @Test
    fun `больше предела заданного человеком не просим`() {
        assertEquals(6_000, encoderAskKbps(6_000, QUALITY_EXTRA_MAX, limitKbps = 6_000))
        assertEquals(6_000, encoderAskKbps(5_000, QUALITY_EXTRA_MAX, limitKbps = 6_000))
        assertEquals(5_200, encoderAskKbps(4_000, QUALITY_EXTRA_MAX, limitKbps = 6_000))
        assertEquals(800, encoderAskKbps(800, qualityExtra = 0.0, limitKbps = 6_000))
    }
}
