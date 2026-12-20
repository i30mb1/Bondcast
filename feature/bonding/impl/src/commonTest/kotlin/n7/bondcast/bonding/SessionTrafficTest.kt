package n7.bondcast.bonding

import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionTrafficTest {

    private val traffic = SessionTraffic()

    private fun send(transport: Transport, bytes: Long) {
        traffic.counter(transport).bytes += bytes
    }

    @Test
    fun `сети считаются отдельно а молчавшие не видны`() {
        send(Transport.WIFI, 700)
        send(Transport.CELLULAR, 300)
        send(Transport.WIFI, 100)
        assertEquals(mapOf(Transport.CELLULAR to 300L, Transport.WIFI to 800L), traffic.snapshot())
    }

    @Test
    fun `новый линк той же сети продолжает счёт`() {
        // сокет сменился, линк переехал на домашний адрес: ячейку он берёт ту же
        val before = traffic.counter(Transport.WIFI)
        before.bytes += 500
        traffic.counter(Transport.WIFI).bytes += 500
        assertEquals(1_000L, traffic.snapshot()[Transport.WIFI])
    }

    @Test
    fun `новый эфир начинается с нуля`() {
        send(Transport.WIFI, 900)
        traffic.reset()
        assertEquals(emptyMap(), traffic.snapshot())
        send(Transport.WIFI, 50)
        assertEquals(mapOf(Transport.WIFI to 50L), traffic.snapshot())
    }

    @Test
    fun `больше четырёх гигабайт не переполняются`() {
        send(Transport.CELLULAR, 5_000_000_000)
        assertEquals(5_000_000_000, traffic.snapshot()[Transport.CELLULAR])
    }
}
