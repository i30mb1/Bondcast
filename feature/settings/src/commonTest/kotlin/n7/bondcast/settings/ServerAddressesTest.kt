package n7.bondcast.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerAddressesTest {

    private val both = ServerAddresses(OUTSIDE, HOME, obsHost = "")

    @Test
    fun `код из самого OBS не трогает адреса сервера`() {
        // OBS на том же компьютере: его адрес и есть домашний
        assertEquals(both, both.withObsCode(HOME))
        assertEquals(both, both.withObsCode(OUTSIDE))
        // OBS на другом компьютере
        assertEquals(both.copy(obsHost = "192.168.31.77"), both.withObsCode("192.168.31.77"))
        assertEquals(both, both.copy(obsHost = "192.168.31.77").withObsCode(HOME))
    }

    @Test
    fun `без домашнего адреса код из OBS работает как раньше`() {
        assertEquals(ServerAddresses(HOME, "", ""), ServerAddresses("", "", "").withObsCode(HOME))
        assertEquals(ServerAddresses(HOME, "", ""), ServerAddresses(OUTSIDE, "", "").withObsCode(HOME))
    }

    @Test
    fun `код из панели главнее прежних адресов`() {
        val own = both.copy(obsHost = "192.168.31.77")
        assertEquals(ServerAddresses("198.51.100.4", "10.0.0.5", ""), own.withServerCode("198.51.100.4", "10.0.0.5", carriesObs = true))
        // про пульт в коде ничего нет — его адрес остаётся
        assertEquals(own.copy(host = "198.51.100.4", homeHost = ""), own.withServerCode("198.51.100.4", null, carriesObs = false))
    }

    @Test
    fun `сохранённые раньше настройки читаются так же`() {
        // прежние версии писали адрес сервера и в пульт
        val saved = StreamSettings(host = OUTSIDE, srtlaHost = OUTSIDE, obsHost = OUTSIDE, homeHost = HOME)
        assertEquals(both, saved.serverAddresses())
        assertEquals(both, saved.copy(obsHost = HOME).serverAddresses())
        assertEquals("192.168.31.77", saved.copy(obsHost = "192.168.31.77").serverAddresses().obsHost)
        assertEquals(ServerAddresses(OUTSIDE, "", "10.0.0.9"), StreamSettings(srtlaHost = OUTSIDE, obsHost = "10.0.0.9").serverAddresses())
        assertEquals(ServerAddresses("obs", "", ""), StreamSettings(obsHost = "obs").serverAddresses())
    }

    private companion object {
        const val HOME = "192.168.31.133"
        const val OUTSIDE = "203.0.113.7"
    }
}
