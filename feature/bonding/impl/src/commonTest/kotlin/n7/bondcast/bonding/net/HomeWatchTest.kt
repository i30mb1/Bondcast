package n7.bondcast.bonding.net

import kotlinx.coroutines.flow.MutableStateFlow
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

    private val online = MutableStateFlow(true)

    private fun TestScope.watch() =
        HomeWatch<String>(backgroundScope, server, homeSearch { _, _ -> }, online) { network, host -> found += network to host }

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
    fun `не отвечает никто и домашний спрашивает каждые две-три секунды`() = runTest {
        online.value = false
        val network = Deaf("wifi")
        watch().start("wifi", network, mayBeHome = true, afterMs = 30_000)
        testScheduler.advanceTimeBy(62_500)
        val tries = network.asked.count { it == "192.168.31.133" }
        assertTrue(tries in 20..121, "за минуту $tries")
        // эфир пошёл другим путём — снова редко
        online.value = true
        network.asked.clear()
        testScheduler.advanceTimeBy(600_000)
        assertTrue(network.asked.count { it == "192.168.31.133" } in 19..22, "${network.asked.size}")
    }

    @Test
    fun `эфир пропал посреди большой паузы и пауза кончается`() = runTest {
        val network = Deaf("wifi")
        watch().start("wifi", network, mayBeHome = true, afterMs = 30_000)
        testScheduler.advanceTimeBy(10_000)
        assertEquals(emptyList(), network.asked)
        online.value = false
        testScheduler.advanceTimeBy(10)
        assertTrue(network.asked.isNotEmpty())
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
