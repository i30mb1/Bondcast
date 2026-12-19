package n7.bondcast.obs

import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.StreamSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class ObsRouteTest {

    private var home: String? = null
    private val failed = mutableListOf<String?>()
    private val route = ObsRoute(
        object : HomeRoute {
            override suspend fun hostFor(server: HomeServer) = home
            override fun failed(host: String?) {
                failed += host
            }

            override fun forget() = Unit
        },
    )

    // прежние версии писали адрес сервера и в пульт, и такие настройки уже на телефонах
    private val saved = StreamSettings(
        host = OUTSIDE,
        bondingEnabled = true,
        srtlaHost = OUTSIDE,
        homeHost = HOME,
        telemetryPassword = "k7m2pqrs",
        obsEnabled = true,
        obsHost = OUTSIDE,
    )

    @Test
    fun `дома пульт идёт на домашний адрес а на улице на основной`() = runTest {
        home = HOME
        assertEquals(HOME, route.hostFor(saved))
        assertEquals(HOME, route.hostFor(saved.copy(obsHost = "")))
        home = null
        assertEquals(OUTSIDE, route.hostFor(saved))
        // код из OBS записал сюда домашний адрес: с улицы по нему не попасть
        assertEquals(OUTSIDE, route.hostFor(saved.copy(obsHost = HOME)))
    }

    @Test
    fun `не ответил и перед повтором адрес выбираем заново`() = runTest {
        home = HOME
        route.hostFor(saved)
        route.failed()
        home = null
        route.hostFor(saved)
        route.failed()
        assertEquals(listOf(HOME, null), failed)
    }

    @Test
    fun `у OBS на другом компьютере свой адрес`() = runTest {
        val other = saved.copy(obsHost = "192.168.31.77")
        home = HOME
        assertEquals("192.168.31.77", route.hostFor(other))
        // не дома: по этому адресу может оказаться чужое устройство
        home = null
        assertEquals(OUTSIDE, route.hostFor(other))
        assertEquals("obs.example.com", route.hostFor(saved.copy(obsHost = "obs.example.com")))
    }

    @Test
    fun `настроенный раньше пульт работает как раньше`() = runTest {
        home = HOME
        val old = saved.copy(homeHost = "", obsHost = HOME)
        assertEquals(HOME, route.hostFor(old))
        assertEquals("", route.hostFor(old.copy(obsHost = "")))
        route.failed()
        assertEquals(emptyList(), failed)
    }

    private companion object {
        const val HOME = "192.168.31.133"
        const val OUTSIDE = "203.0.113.7"
    }
}
