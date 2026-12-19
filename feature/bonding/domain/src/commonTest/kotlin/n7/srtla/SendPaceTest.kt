package n7.srtla

import n7.srtla.abr.SendPace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SendPaceTest {

    private val sec = 1_000_000_000L

    @Test
    fun raisesAtOnceAndLowersOnlyWhenBufferDrained() {
        val pace = SendPace()
        assertTrue(pace.onBitrate(4_000, 0))
        assertFalse(pace.onBitrate(1_000, sec))
        assertFalse(pace.onStats(sndBufferMs = 900, rttMs = 60, nowNanos = sec))
        assertEquals(4_000, pace.kbps)
        assertTrue(pace.onStats(sndBufferMs = 100, rttMs = 60, nowNanos = 2 * sec))
        assertEquals(1_000, pace.kbps)
    }

    @Test
    fun longRttIsNotABacklog() {
        val pace = SendPace()
        pace.onBitrate(4_000, 0)
        pace.onBitrate(1_000, 0)
        assertTrue(pace.onStats(sndBufferMs = 420, rttMs = 300, nowNanos = sec))
    }

    @Test
    fun lowersAnywayAfterTimeout() {
        val pace = SendPace()
        pace.onBitrate(4_000, 0)
        pace.onBitrate(1_000, 0)
        pace.onBitrate(1_100, 3 * sec)
        assertTrue(pace.onStats(sndBufferMs = 1_500, rttMs = 60, nowNanos = 5 * sec))
        assertEquals(1_100, pace.kbps)
    }
}
