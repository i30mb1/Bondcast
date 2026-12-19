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
        pace.onStats(sndBufferMs = 900, rttMs = 60, nowNanos = sec)
        assertTrue(pace.kbps >= 4_000, "${pace.kbps}")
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
        pace.onStats(sndBufferMs = 1_500, rttMs = 60, nowNanos = 5 * sec)
        assertTrue(pace.kbps in 1_100..1_500, "${pace.kbps}")
        pace.onStats(sndBufferMs = 100, rttMs = 60, nowNanos = 6 * sec)
        assertEquals(1_100, pace.kbps)
    }

    @Test
    fun `полный буфер при свободной сети ускоряет отправку`() {
        val pace = SendPace()
        pace.onBitrate(800, 0)
        repeat(10) { pace.onStats(sndBufferMs = 1_400, rttMs = 70, nowNanos = sec + it * sec / 5) }
        assertEquals(3_200, pace.kbps)
        pace.onStats(sndBufferMs = 90, rttMs = 70, nowNanos = 4 * sec)
        assertEquals(800, pace.kbps)
    }

    @Test
    fun `чуть полный буфер темп не разгоняет`() {
        val pace = SendPace()
        pace.onBitrate(800, 0)
        repeat(20) { pace.onStats(sndBufferMs = 375, rttMs = 60, nowNanos = sec + it * sec / 5) }
        assertEquals(800, pace.kbps)
    }

    @Test
    fun `в забитую сеть быстрее не льём`() {
        val pace = SendPace()
        pace.onBitrate(800, 0)
        pace.onStats(sndBufferMs = 90, rttMs = 70, nowNanos = sec / 2)
        repeat(20) { pace.onStats(sndBufferMs = 1_400, rttMs = 400 + it * 100, nowNanos = sec + it * sec / 5) }
        assertEquals(800, pace.kbps)
    }
}
