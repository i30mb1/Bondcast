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

    @Test
    fun `буфер копится и темп сразу не ниже настоящего потока`() {
        val pace = SendPace()
        pace.onBitrate(1_500, 0)
        pace.onStats(sndBufferMs = 600, rttMs = 40, nowNanos = sec, inputKbps = 2_800)
        // остальное добавляют приложение и libsrt: звук, 15 % и ещё 25 %
        assertTrue((pace.kbps + 128) * 1.15 * 1.25 > 2_800 * 1.1, "${pace.kbps}")
    }

    @Test
    fun `на дне с полным буфером темп поднимается выше потока непослушного кодера`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        repeat(15) { pace.onStats(sndBufferMs = 1_500, rttMs = 35, nowNanos = sec + it * sec / 5, inputKbps = 2_800) }
        assertTrue((pace.kbps + 128) * 1.15 * 1.25 > 2_800 * 1.5, "${pace.kbps}")
    }

    @Test
    fun `где сеть забилась от разгона второй раз подходим ниже`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        repeat(15) { pace.onStats(sndBufferMs = 1_500, rttMs = 35, nowNanos = sec + it * sec / 5, inputKbps = 2_800) }
        val jammed = pace.kbps
        pace.onStats(sndBufferMs = 1_500, rttMs = 400, nowNanos = 5 * sec, inputKbps = 2_800)
        assertEquals(150, pace.kbps)
        pace.onStats(sndBufferMs = 1_500, rttMs = 35, nowNanos = 6 * sec, inputKbps = 2_800)
        assertTrue(pace.kbps in 600..jammed * 3 / 4, "${pace.kbps} после $jammed")
    }

    @Test
    fun `в забитой сети настоящий поток темп не поднимает`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        pace.onStats(sndBufferMs = 90, rttMs = 35, nowNanos = sec, inputKbps = 300)
        pace.onStats(sndBufferMs = 1_500, rttMs = 900, nowNanos = 2 * sec, inputKbps = 2_800)
        assertEquals(150, pace.kbps)
    }
}
