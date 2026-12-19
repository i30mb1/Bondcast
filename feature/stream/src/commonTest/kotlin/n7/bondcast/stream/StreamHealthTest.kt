package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

class StreamHealthTest {

    @Test
    fun `простая картинка весит мало и связь не ругают`() {
        assertEquals(HealthLevel.OK, overall(sendRateKbps = 400, rttMs = 25, sndBufferMs = 30))
    }

    @Test
    fun `поток ниже цели и буфер полон значит связь рвётся`() {
        assertEquals(HealthLevel.BAD, overall(sendRateKbps = 400, rttMs = 90, sndBufferMs = 600))
    }

    @Test
    fun `выброшенные пакеты видны и при малом потоке`() {
        assertEquals(HealthLevel.BAD, overall(sendRateKbps = 400, rttMs = 25, sndBufferMs = 30, dropped = 5))
    }

    private fun overall(sendRateKbps: Int, rttMs: Int, sndBufferMs: Int, dropped: Int = 0): HealthLevel {
        val before = stats(sendRateKbps, rttMs, sndBufferMs, dropped = 0)
        val now = stats(sendRateKbps, rttMs, sndBufferMs, dropped)
        return streamHealth(before, now, elapsedMs = 1_000, targetKbps = 4_500, latencyMs = 1_000).overall
    }

    private fun stats(sendRateKbps: Int, rttMs: Int, sndBufferMs: Int, dropped: Int) = StreamStats(
        sendRateKbps = sendRateKbps,
        rttMs = rttMs,
        pktLossTotal = 0,
        pktRetransTotal = 0,
        pktDropTotal = dropped,
        sndBufferMs = sndBufferMs,
        bandwidthKbps = 5_000,
        confirmedBytesTotal = 1_000_000,
        encoderLagMs = 0,
    )
}
