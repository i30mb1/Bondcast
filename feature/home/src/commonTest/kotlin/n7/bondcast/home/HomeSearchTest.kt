package n7.bondcast.home

import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeSearchTest {

    private val news = ArrayList<List<String>>()
    private val search = HomeSearch(HomeCheckImpl()) { _, hosts -> news += hosts }

    private suspend fun find(network: HomeNetwork, server: HomeServer = SERVER, atHome: Boolean = true, graceMs: Long = 2_000) =
        search.find(server, network, atHome, timeoutMs = 2_000, graceMs = graceMs)

    private fun TestScope.took(limitMs: Long) = assertTrue(currentTime <= limitMs, "ждали $currentTime мс, а можно $limitMs")

    @Test
    fun `дома сервер находится сразу а молчание внешнего адреса не мешает`() = runTest {
        // так и бывает: роутер не пускает из дома на собственный внешний адрес
        assertEquals(HOME, find(FakeNetwork("wifi", mapOf(HOME to ours()))).host)
        took(10)
        assertEquals(emptyList(), news)
    }

    @Test
    fun `в кафе по домашнему адресу чужое устройство и телефон туда не идёт`() = runTest {
        val printer = FakeNetwork.Device { "HTTP/1.1 200 OK\r\n\r\nпринтер".encodeToByteArray() }
        val result = find(FakeNetwork("cafe", mapOf(HOME to printer, OUTSIDE to ours(delayMs = 60))))
        assertEquals(HomeSearch.Result(host = null, answered = true), result)
        took(60)
    }

    @Test
    fun `внешний ответил и домашний ждём недолго`() = runTest {
        assertEquals(null, find(FakeNetwork("cafe", mapOf(OUTSIDE to ours(delayMs = 60))), graceMs = 200).host)
        took(260)
    }

    @Test
    fun `никто не отвечает и поиск кончается вовремя`() = runTest {
        assertEquals(HomeSearch.Result(host = null, answered = false), find(FakeNetwork("cafe", emptyMap())))
        took(2_000)
    }

    @Test
    fun `компьютер сменил домашний адрес и телефон узнаёт новый без кода`() = runTest {
        val fresh = "192.168.31.140"
        val network = FakeNetwork("wifi", mapOf(OUTSIDE to ours(home = listOf(fresh), delayMs = 60), fresh to ours(home = listOf(fresh))))
        assertEquals(fresh, find(network).host)
        took(70)
        assertEquals(listOf(listOf(fresh)), news)
        // дальше спрашивает уже новый, даже пока настройки не перечитаны
        network.asked.clear()
        assertEquals(fresh, find(network).host)
        assertEquals(listOf(fresh), network.asked - OUTSIDE)
        assertEquals(1, news.size)
    }

    @Test
    fun `новый адрес принесла сотовая и ждущему поиску по Wi-Fi не надо досиживать паузу`() = runTest {
        val fresh = "192.168.31.140"
        val waiting = async { search.awaitNews(30_000) }
        testScheduler.runCurrent()
        val cellular = FakeNetwork("lte", mapOf(OUTSIDE to ours(home = listOf(fresh), delayMs = 80)))
        assertEquals(HomeSearch.Result(host = null, answered = true), find(cellular, atHome = false))
        waiting.await()
        took(80)
        assertEquals(listOf(OUTSIDE), cellular.asked)
        assertEquals(fresh, find(FakeNetwork("wifi", mapOf(fresh to ours(home = listOf(fresh))))).host)
    }

    @Test
    fun `новому адресу верим только после проверки`() = runTest {
        val fresh = "192.168.31.140"
        val stranger = FakeNetwork.Device { "HTTP/1.1 200 OK\r\n\r\n{}".encodeToByteArray() }
        assertEquals(null, find(FakeNetwork("cafe", mapOf(OUTSIDE to ours(home = listOf(fresh)), fresh to stranger))).host)
    }

    @Test
    fun `посторонний не может подсунуть новый адрес`() = runTest {
        val liar = ours(password = "чужой", home = listOf("192.168.31.66"))
        find(FakeNetwork("cafe", mapOf(HOME to liar, OUTSIDE to liar)))
        assertEquals(emptyList(), news)
    }

    @Test
    fun `сервер не знает своего адреса и найденный не забывается`() = runTest {
        assertEquals(HOME, find(FakeNetwork("wifi", mapOf(HOME to ours(home = emptyList())))).host)
        assertEquals(HOME, find(FakeNetwork("wifi", mapOf(HOME to ours(home = listOf("10.0.0.5"))))).host)
        assertEquals(listOf(listOf(HOME, "10.0.0.5")), news)
    }

    @Test
    fun `выученное у одного сервера не достаётся другому`() = runTest {
        find(FakeNetwork("wifi", mapOf(OUTSIDE to ours(home = listOf("192.168.31.140")))))
        val other = HomeServer(listOf("10.0.0.9"), "198.51.100.1", 5000, "другой пароль")
        val network = FakeNetwork("wifi", emptyMap())
        find(network, other)
        assertEquals(listOf("10.0.0.9", "198.51.100.1"), network.asked)
        assertFalse(news.isEmpty())
    }
}
