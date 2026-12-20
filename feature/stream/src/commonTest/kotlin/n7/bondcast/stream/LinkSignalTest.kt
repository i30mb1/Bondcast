package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkSignalTest {

    private val live = StreamPhase.Live(sinceEpochMs = 0)
    private val retrying = StreamPhase.Retrying(attempt = 5, cause = null)

    @Test
    fun `во время обрыва горит один красный столбик`() {
        assertEquals(LinkSignal.BAD, linkSignal(retrying, trouble = false, reconnecting = true))
        assertEquals(1, LinkSignal.BAD.bars)
    }

    @Test
    fun `повторная попытка подключения остаётся красной`() {
        assertEquals(LinkSignal.BAD, linkSignal(StreamPhase.Connecting, trouble = false, reconnecting = true))
    }

    @Test
    fun `без эфира и при первом подключении столбики тусклые`() {
        for (phase in listOf(StreamPhase.Idle, StreamPhase.Connecting)) {
            assertEquals(LinkSignal.OFF, linkSignal(phase, trouble = false, reconnecting = false), "$phase")
        }
    }

    @Test
    fun `пока эфир идёт красного нет`() {
        assertEquals(LinkSignal.GOOD, linkSignal(live, trouble = false, reconnecting = false))
        assertEquals(LinkSignal.WARN, linkSignal(live, trouble = true, reconnecting = false))
    }

    private fun health(loss: Int = 0, buffer: Int = 0, dropped: Int = 0): StreamHealth {
        val before = StreamStats(
            sendRateKbps = 4_000,
            rttMs = 200,
            pktLossTotal = 0,
            pktRetransTotal = 0,
            pktDropTotal = 0,
            sndBufferMs = 0,
            bandwidthKbps = 9_000,
            confirmedBytesTotal = 0,
            encoderLagMs = 0,
        )
        val now = before.copy(pktLossTotal = loss, pktRetransTotal = loss, pktDropTotal = dropped, sndBufferMs = buffer)
        return streamHealth(before, now, elapsedMs = 1_000, targetKbps = 4_000, latencyMs = 1_000)
    }

    private fun WeakLink.seconds(count: Int, health: StreamHealth?, bitrate: Int = 4_000, max: Int = 8_000): Boolean =
        List(count) { update(health, bitrate, max) }.last()

    @Test
    fun `потери и задержка сами по себе значок не желтят`() {
        assertFalse(WeakLink().seconds(60, health(loss = 30)))
    }

    @Test
    fun `желтеет когда данные копятся несколько секунд`() {
        val weak = WeakLink()
        assertFalse(weak.seconds(2, health(buffer = 700)))
        assertTrue(weak.seconds(1, health(buffer = 700)))
        // одна спокойная секунда ещё не значит что прошло
        assertTrue(weak.seconds(4, health()))
        assertFalse(weak.seconds(1, health()))
    }

    @Test
    fun `редкие заминки не складываются в беду`() {
        val weak = WeakLink()
        repeat(20) {
            assertFalse(weak.seconds(2, health(dropped = 5)))
            assertFalse(weak.seconds(2, health()))
        }
    }

    @Test
    fun `сильно сжатая картинка это слабая связь`() {
        assertTrue(WeakLink().seconds(3, health(), bitrate = 700))
        assertFalse(WeakLink().seconds(3, health(), bitrate = 1_500))
    }

    @Test
    fun `порог сжатой картинки не растёт вместе с потолком`() {
        for (max in listOf(4_500, 8_000, 20_000)) {
            assertTrue(WeakLink().seconds(3, health(), bitrate = 1_100, max), "$max")
            assertFalse(WeakLink().seconds(3, health(), bitrate = 1_200, max), "$max")
        }
    }

    @Test
    fun `кто сам попросил мало не видит вечно жёлтый значок`() {
        assertFalse(WeakLink().seconds(60, health(), bitrate = 1_000, max = 1_000))
    }
}
