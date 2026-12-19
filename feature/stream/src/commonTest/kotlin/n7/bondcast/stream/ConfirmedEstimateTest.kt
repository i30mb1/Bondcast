package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

class ConfirmedEstimateTest {

    private val estimate = ConfirmedEstimate()

    @Test
    fun `пока ничего не выброшено это всё ушедшее`() {
        assertEquals(10 * PACKET, estimate.total(10 * PACKET, 0))
        assertEquals(25 * PACKET, estimate.total(25 * PACKET, 0))
    }

    @Test
    fun `выброшенное в пути не считается`() {
        estimate.total(100 * PACKET, 0)
        assertEquals(110 * PACKET, estimate.total(150 * PACKET, 40))
    }

    @Test
    fun `неотправленное и выброшенное не загоняет счёт в минус`() {
        estimate.total(100 * PACKET, 0)
        // полминуты затора: ушло 50 пакетов, а выброшено 900
        assertEquals(100 * PACKET, estimate.total(150 * PACKET, 900))
        // сеть ожила — и видно это сразу, а не через 850 пакетов
        assertEquals(180 * PACKET, estimate.total(230 * PACKET, 900))
    }

    @Test
    fun `новое соединение считается с нуля`() {
        estimate.total(500 * PACKET, 30)
        assertEquals(5 * PACKET, estimate.total(5 * PACKET, 0))
        estimate.total(50 * PACKET, 0)
        estimate.reset()
        assertEquals(7 * PACKET, estimate.total(7 * PACKET, 0))
    }

    private companion object {
        const val PACKET = 1_360L
    }
}
