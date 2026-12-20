package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

internal fun link(transport: Transport, works: Boolean = true, spare: Boolean = false) = LinkInfo(
    id = transport.ordinal,
    transport = transport,
    reg = if (works) RegState.ACTIVE else RegState.WAIT_REG2,
    alive = works,
    sendRateKbps = if (works) 1_000 else 0,
    queueMs = 0,
    inFlight = 0,
    window = 0,
    spare = spare,
)

class NetworkStatesTest {

    private val states = NetworkStates()

    private fun at(second: Int, vararg links: LinkInfo) = states.update(second.seconds, links.toList())

    @Test
    fun `сеть на подхвате отличается от работающей`() {
        val seen = at(0, link(Transport.WIFI), link(Transport.CELLULAR, spare = true))
        assertEquals(mapOf(Transport.WIFI to NetworkState.WORKS, Transport.CELLULAR to NetworkState.SPARE), seen)
    }

    @Test
    fun `новая сеть сначала подключается и только потом молчит`() {
        assertEquals(NetworkState.CONNECTING, at(0, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.CONNECTING, at(7, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.SILENT, at(8, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.WORKS, at(9, link(Transport.WIFI))[Transport.WIFI])
    }

    @Test
    fun `заминка на пару секунд не видна`() {
        at(0, link(Transport.WIFI))
        assertEquals(NetworkState.WORKS, at(10, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.WORKS, at(12, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.CONNECTING, at(13, link(Transport.WIFI, works = false))[Transport.WIFI])
        assertEquals(NetworkState.SILENT, at(18, link(Transport.WIFI, works = false))[Transport.WIFI])
    }

    @Test
    fun `вернувшаяся сеть начинает счёт заново`() {
        at(0, link(Transport.WIFI, works = false))
        at(20)
        assertEquals(NetworkState.CONNECTING, at(21, link(Transport.WIFI, works = false))[Transport.WIFI])
    }

    @Test
    fun `из двух линков одной сети хватает одного живого`() {
        assertEquals(NetworkState.WORKS, at(0, link(Transport.WIFI, works = false), link(Transport.WIFI))[Transport.WIFI])
    }
}
