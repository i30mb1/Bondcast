package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

class ConfirmedBytesTest {

    private val confirmed = ConfirmedBytes()

    @Test
    fun `подтверждено то чего уже нет в буфере`() {
        repeat(100) { confirmed.onSent(PAYLOAD) }
        assertEquals(90 * PACKET, confirmed.total(bufferBytes = 10 * PACKET.toInt(), droppedBytes = 0))
    }

    @Test
    fun `сервер молчит и выброшенное не считается`() {
        repeat(100) { confirmed.onSent(PAYLOAD) }
        val before = confirmed.total(bufferBytes = 0, droppedBytes = 0)
        repeat(1_000) { confirmed.onSent(PAYLOAD) }
        assertEquals(before, confirmed.total(bufferBytes = 145 * PACKET.toInt(), droppedBytes = 855 * PACKET))
    }

    @Test
    fun `libsrt не ответила и число прежнее`() {
        repeat(10) { confirmed.onSent(PAYLOAD) }
        val before = confirmed.total(bufferBytes = 4 * PACKET.toInt(), droppedBytes = 0)
        repeat(10) { confirmed.onSent(PAYLOAD) }
        assertEquals(before, confirmed.total(bufferBytes = null, droppedBytes = 0))
    }

    @Test
    fun `пакет попал в буфер раньше чем в счёт`() {
        repeat(10) { confirmed.onSent(PAYLOAD) }
        val before = confirmed.total(bufferBytes = 0, droppedBytes = 0)
        assertEquals(before, confirmed.total(bufferBytes = PACKET.toInt(), droppedBytes = 0))
    }

    @Test
    fun `без точного счёта выброшенное вычитается из ушедшего`() {
        assertEquals(10 * PACKET, stats(dropped = 500).confirmedBytesTotal)
        // неотправленное выбрасывается тоже, и оценка не должна уходить ниже нуля
        assertEquals(0, stats(dropped = 600).confirmedBytesTotal)
    }

    private fun stats(dropped: Int) = StreamStats(
        sendRateKbps = 300,
        rttMs = 20_558,
        pktLossTotal = 0,
        pktRetransTotal = 0,
        pktDropTotal = dropped,
        sndBufferMs = 1_510,
        bandwidthKbps = 0,
        deliveredBytesTotal = 510 * PACKET,
        encoderLagMs = 0,
    )

    private companion object {
        const val PAYLOAD = 1_316
        const val PACKET = 1_360L
    }
}
