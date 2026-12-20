package n7.srtla

import n7.srtla.abr.encoderAskKbps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EncoderAskTest {
    @Test
    fun `на слабой сети просим ровно столько сколько решил автобитрейт`() {
        for (kbps in listOf(150, 500, 800, 1_500)) assertEquals(kbps, encoderAskKbps(kbps))
    }

    @Test
    fun `на хорошей сети просим с запасом на качество`() {
        assertEquals(3_250, encoderAskKbps(2_500))
        assertEquals(5_850, encoderAskKbps(4_500))
    }

    @Test
    fun `просьба растёт вместе с битрейтом без скачков`() {
        for (kbps in 150..6_000 step 10) assertTrue(encoderAskKbps(kbps + 10) - encoderAskKbps(kbps) in 10..25, "$kbps")
    }
}
