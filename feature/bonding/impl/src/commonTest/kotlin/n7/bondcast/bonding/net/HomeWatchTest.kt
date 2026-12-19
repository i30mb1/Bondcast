package n7.bondcast.bonding.net

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeNetwork
import n7.bondcast.home.HomeServer
import n7.bondcast.home.homeSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeWatchTest {

    private val server = HomeServer(listOf("192.168.31.133"), "203.0.113.7", 5000, "пароль")
    private val found = ArrayList<Pair<String, String>>()

    /** Молчит: соединение не открывается сразу. */
    private class Deaf(override val key: Any) : HomeNetwork {
        val asked = ArrayList<String>()
        override suspend fun exchange(host: String, port: Int, request: ByteArray): ByteArray? {
            asked += host
            return null
        }
    }

    private fun TestScope.watch() = HomeWatch<String>(backgroundScope, server, homeSearch { _, _ -> }) { network, host -> found += network to host }

    @Test
    fun `на улице спрашивает всё реже`() = runTest {
        val network = Deaf("cafe")
        watch().start("cafe", network, mayBeHome = true, afterMs = 0)
        testScheduler.advanceTimeBy(600_000)
        val tries = network.asked.count { it == "192.168.31.133" }
        assertTrue(tries in 20..25, "за десять минут $tries")
        assertEquals(emptyList(), found)
    }

    @Test
    fun `по сотовой домашний адрес не спрашивает никогда`() = runTest {
        val network = Deaf("lte")
        watch().start("lte", network, mayBeHome = false, afterMs = 0)
        testScheduler.advanceTimeBy(600_000)
        assertEquals(List(3) { "203.0.113.7" }, network.asked)
    }

    @Test
    fun `сеть пропала и поиск в ней кончился`() = runTest {
        val network = Deaf("cafe")
        val watch = watch()
        watch.start("cafe", network, mayBeHome = true, afterMs = 0)
        testScheduler.advanceTimeBy(100)
        watch.stop("cafe")
        val before = network.asked.size
        testScheduler.advanceTimeBy(600_000)
        assertEquals(before, network.asked.size)
    }
}
