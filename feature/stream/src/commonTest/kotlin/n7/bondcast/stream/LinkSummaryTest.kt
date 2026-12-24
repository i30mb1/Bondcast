package n7.bondcast.stream

import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinkSummaryTest {

    @Test
    fun `доли сетей складываются ровно в сто`() {
        val summary = linkSummary(
            links = listOf(link(Transport.WIFI).copy(sendRateKbps = 4_060), link(Transport.CELLULAR).copy(sendRateKbps = 1_060)),
            states = mapOf(Transport.WIFI to NetworkState.WORKS, Transport.CELLULAR to NetworkState.WORKS),
            traffic = emptyMap(),
        )
        assertEquals(listOf(41, 11), summary.rows.map { it.tenths })
        assertEquals(2, summary.carrying)
        // 78,8 и 21,2: остаток округления достаётся самой быстрой
        assertEquals(listOf(79, 21), summary.rows.map { it.percent })
    }

    @Test
    fun `два линка одной сети складываются в одну строку`() {
        val summary = linkSummary(
            links = listOf(link(Transport.WIFI).copy(sendRateKbps = 1_000), link(Transport.WIFI).copy(sendRateKbps = 500)),
            states = mapOf(Transport.WIFI to NetworkState.WORKS),
            traffic = mapOf(Transport.WIFI to 10L),
        )
        assertEquals(15, summary.rows.single().tenths)
        assertEquals(100, summary.rows.single().percent)
    }

    @Test
    fun `служебный шёпот запасной и молчащей сети скоростью не считается`() {
        val summary = linkSummary(
            links = listOf(link(Transport.WIFI).copy(sendRateKbps = 80), link(Transport.CELLULAR).copy(sendRateKbps = 4_000)),
            states = mapOf(Transport.WIFI to NetworkState.SPARE, Transport.CELLULAR to NetworkState.WORKS),
            traffic = emptyMap(),
        )
        assertEquals(0, summary.rows.first { it.network == Transport.WIFI }.tenths)
        assertEquals(1, summary.carrying)
    }

    @Test
    fun `ушедшая сеть остаётся со своим итогом`() {
        val summary = linkSummary(
            links = listOf(link(Transport.CELLULAR)),
            states = mapOf(Transport.CELLULAR to NetworkState.WORKS),
            traffic = mapOf(Transport.WIFI to 386_000_000L),
        )
        val wifi = summary.rows.first()
        assertEquals(Transport.WIFI, wifi.network)
        assertEquals(null, wifi.state)
        assertEquals(386_000_000L, wifi.bytes)
    }

    @Test
    fun `до первого эфира показывать нечего`() {
        assertTrue(linkSummary(emptyList(), emptyMap(), emptyMap()).rows.isEmpty())
    }
}
