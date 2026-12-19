package n7.bondcast.home

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeRouteTest {

    private var network: FakeNetwork? = null
    private val search = HomeSearch(HomeCheckImpl()) { _, _ -> }

    private val home = FakeNetwork("home", mapOf(HOME to ours()))
    private val street = FakeNetwork("cafe", mapOf(OUTSIDE to ours(delayMs = 60)))

    private fun TestScope.route() = HomeRouteImpl(search, { network }, testTimeSource, backgroundScope)

    @Test
    fun `дома домашний адрес на улице внешний и обратно`() = runTest {
        val route = route()
        network = home
        assertEquals(HOME, route.hostFor(SERVER))
        network = street
        assertEquals(null, route.hostFor(SERVER))
        // сотовая: проверять нечего, и ждать нечего
        network = null
        val before = currentTime
        assertEquals(null, route.hostFor(SERVER))
        assertEquals(before, currentTime)
        network = home
        assertEquals(HOME, route.hostFor(SERVER))
    }

    @Test
    fun `ответ помнит недолго и заново не спрашивает`() = runTest {
        val route = route()
        network = home
        repeat(5) { route.hostFor(SERVER) }
        assertEquals(1, home.asked.count { it == HOME })
        delay(16_000)
        route.hostFor(SERVER)
        assertEquals(2, home.asked.count { it == HOME })
    }

    @Test
    fun `эфир и данные о нём спрашивают разом а проверка одна`() = runTest {
        val route = route()
        network = home
        val answers = List(3) { async { route.hostFor(SERVER) } }.map { it.await() }
        assertEquals(listOf<String?>(HOME, HOME, HOME), answers)
        assertEquals(1, home.asked.count { it == HOME })
    }

    @Test
    fun `адрес подвёл и проверяется заново`() = runTest {
        val route = route()
        network = home
        route.hostFor(SERVER)
        route.forget()
        route.hostFor(SERVER)
        assertEquals(2, home.asked.count { it == HOME })
    }

    @Test
    fun `ответ опоздал к старту и достаётся следующей попытке`() = runTest {
        // роутер не пускает на внешний адрес, а телефон занят: каждый ответ приходит на секунду позже
        network = FakeNetwork("home", mapOf(HOME to ours(delayMs = 1_000)))
        val route = route()
        assertEquals(null, route.hostFor(SERVER))
        assertEquals(600, currentTime)
        delay(3_000)
        // попытка по внешнему не удалась, но домашний за это время нашёлся
        route.failed(null)
        assertEquals(HOME, route.hostFor(SERVER))
        assertEquals(3_600, currentTime)
        route.failed(HOME)
        assertEquals(null, route.hostFor(SERVER))
    }

    @Test
    fun `следующая попытка ждёт ту же проверку а не начинает новую`() = runTest {
        val slow = FakeNetwork("home", mapOf(HOME to ours(delayMs = 1_000)))
        network = slow
        val route = route()
        assertEquals(null, route.hostFor(SERVER))
        assertEquals(HOME, route.hostFor(SERVER))
        assertEquals(1, slow.asked.count { it == HOME })
    }

    @Test
    fun `в чужом Wi-Fi старт задерживается незаметно`() = runTest {
        network = street
        route().hostFor(SERVER)
        assertTrue(currentTime <= 260, "$currentTime")
        network = FakeNetwork("глухая", emptyMap())
        val before = currentTime
        route().hostFor(SERVER)
        assertTrue(currentTime - before <= 600, "${currentTime - before}")
    }
}
