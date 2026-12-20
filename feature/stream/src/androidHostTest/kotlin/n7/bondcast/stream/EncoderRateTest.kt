package n7.bondcast.stream

import n7.srtla.abr.QUALITY_EXTRA_MAX
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EncoderRateTest {
    private val rate = EncoderRate(supportsCbr = { it == "video/hevc" })

    private fun ask(kbps: Int) = rate.askKbps(kbps, QUALITY_EXTRA_MAX, limitKbps = Int.MAX_VALUE)

    @Test
    fun `запас просим только у кодера с постоянным битрейтом`() {
        rate.choose("video/hevc", wanted = true)
        assertTrue(rate.created(fallback = false))
        assertEquals(10_400, ask(8_000))
        rate.choose("video/avc", wanted = true)
        assertFalse(rate.created(fallback = false))
        assertEquals(8_000, ask(8_000))
    }

    @Test
    fun `запасной кодер и после переподключения остаётся непослушным`() {
        rate.choose("video/hevc", wanted = true)
        assertTrue(rate.created(fallback = false))
        assertFalse(rate.created(fallback = true))
        // настройка та же, и StreamPack оставляет прежний кодер
        rate.choose("video/hevc", wanted = true)
        assertEquals(8_000, ask(8_000))
    }

    @Test
    fun `новый кодер после запасного снова послушный`() {
        rate.choose("video/hevc", wanted = true)
        rate.created(fallback = true)
        rate.choose("video/hevc", wanted = true)
        rate.created(fallback = false)
        assertEquals(10_400, ask(8_000))
    }

    @Test
    fun `прямому Twitch просим ровно заданное`() {
        rate.choose("video/hevc", wanted = false)
        assertFalse(rate.created(fallback = false))
        assertEquals(6_000, ask(6_000))
    }
}
