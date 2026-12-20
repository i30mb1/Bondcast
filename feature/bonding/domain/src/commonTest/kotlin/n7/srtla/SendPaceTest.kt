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

    @Test
    fun `после домашнего Wi-Fi сотовая через десять секунд уже не затор`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        repeat(600) { pace.onStats(sndBufferMs = 20, rttMs = 8, nowNanos = it * sec / 5, inputKbps = 600) }
        repeat(55) { pace.onStats(sndBufferMs = 1_500, rttMs = 79, nowNanos = 120 * sec + it * sec / 5, inputKbps = 620) }
        // буфер пустеет, только когда отдаём больше, чем приходит
        assertTrue((pace.kbps + 128) * 1.15 * 1.25 > 620 * 1.5, "${pace.kbps}")
    }

    @Test
    fun `заготовка libsrt не делает далёкий сервер затором`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        repeat(10) { pace.onStats(sndBufferMs = 100, rttMs = 100, nowNanos = it * sec / 5) }
        repeat(60) { pace.onStats(sndBufferMs = 1_500, rttMs = 700 + it % 3 * 10, nowNanos = 2 * sec + it * sec / 5, inputKbps = 620) }
        assertTrue((pace.kbps + 128) * 1.15 * 1.25 > 620 * 1.5, "${pace.kbps}")
    }

    @Test
    fun `растущая минуту очередь нормой не становится`() {
        val pace = SendPace()
        pace.onBitrate(150, 0)
        pace.onStats(sndBufferMs = 90, rttMs = 60, nowNanos = 0, inputKbps = 600)
        repeat(300) {
            pace.onStats(sndBufferMs = 1_500, rttMs = 400 + it * 20, nowNanos = sec + it * sec / 5, inputKbps = 620)
            assertEquals(150, pace.kbps, "на ${it / 5}-й секунде")
        }
    }

    /** Сеть упала: битрейт обвалили до двух мегабит, в буфере секунда с лишним старого видео, а RTT ещё не вырос. */
    private fun SendPace.crash(fromKbps: Int): List<Int> {
        onBitrate(fromKbps, 0)
        onStats(sndBufferMs = 90, rttMs = 60, nowNanos = sec / 2, inputKbps = fromKbps)
        onBitrate(2_000, sec)
        return List(8) {
            onStats(sndBufferMs = 1_400, rttMs = 60, nowNanos = sec + it * sec / 5, inputKbps = fromKbps)
            kbps
        }
    }

    @Test
    fun `обвал с высокого битрейта секунду не разгоняет темп а сразу снижает`() {
        val paces = SendPace().crash(8_000)
        assertTrue(paces.take(5).all { it == 2_000 }, "$paces")
        assertTrue(paces.last() > 2_000, "через секунду буфер снова опустошаем: $paces")
    }

    @Test
    fun `обвал с обычного битрейта темп держит`() {
        val paces = SendPace().crash(4_500)
        assertTrue(paces.all { it >= 4_500 }, "$paces")
    }
}
