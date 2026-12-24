package n7.bondcast.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkTest {

    @Test
    fun `домашние адреса`() {
        val hosts = listOf(
            "192.168.31.133", " 10.0.0.5 ", "172.16.0.1", "172.31.255.1", "169.254.1.1", "100.64.0.1", "100.127.0.1",
            "my-pc", "MY-PC.local", "server.lan", "pc.home.arpa", "nas.local.", "fe80::1%wlan0", "[fd00::5]", "::ffff:192.168.1.2",
        )
        assertEquals(emptyList(), hosts.filterNot(::isLocalNetworkHost))
    }

    @Test
    fun `адреса из интернета и сам телефон`() {
        val hosts = listOf(
            "", "  ", "8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.1.1", "100.63.0.1", "100.128.0.1", "11.0.0.1",
            "stream.example.org", "my.duckdns.org", "localhost", "127.0.0.1", "::1", "2001:db8::1", "[2a00::1]", "local.example.org",
        )
        assertEquals(emptyList(), hosts.filter(::isLocalNetworkHost))
    }

    @Test
    fun `важен только адрес куда правда идём`() {
        val lan = "192.168.1.5"
        val wan = "8.8.8.8"
        assertTrue(StreamSettings(host = lan).usesLocalNetwork)
        // без бондинга адрес бондинга не нужен, и наоборот
        assertFalse(StreamSettings(host = wan, srtlaHost = lan).usesLocalNetwork)
        assertFalse(StreamSettings(host = lan, srtlaHost = wan, bondingEnabled = true).usesLocalNetwork)
        assertTrue(StreamSettings(host = wan, srtlaHost = lan, bondingEnabled = true).usesLocalNetwork)
        assertFalse(StreamSettings(host = lan, twitchDirectEnabled = true).usesLocalNetwork)
        // пульт OBS работает и при внешнем сервере
        assertFalse(StreamSettings(host = wan, obsHost = lan).usesLocalNetwork)
        assertTrue(StreamSettings(host = wan, obsHost = lan, obsEnabled = true).usesLocalNetwork)
        // с Twitch напрямую пульта нет, даже если он запомнен
        assertFalse(StreamSettings(host = wan, obsHost = lan, obsEnabled = true, twitchDirectEnabled = true).usesLocalNetwork)
    }

    @Test
    fun `с Twitch напрямую домашняя сеть нужна только мемам`() {
        val direct = StreamSettings(host = "192.168.1.5", telemetryPassword = "k7m2pqrs", twitchDirectEnabled = true)
        assertTrue(direct.usesLocalNetwork)
        // эфир выйдет и без неё, пугать отказом нечем
        assertFalse(direct.needsLocalNetwork)
        assertFalse(direct.copy(memesEnabled = false).usesLocalNetwork)
        // без пароля сервер мемы не отдаст
        assertFalse(direct.copy(telemetryPassword = "").usesLocalNetwork)
        val outside = direct.copy(host = "8.8.8.8")
        assertFalse(outside.usesLocalNetwork)
        assertTrue(outside.copy(homeHost = "192.168.1.5").usesLocalNetwork)
        assertTrue(outside.copy(bondingEnabled = true, srtlaHost = "192.168.1.5").usesLocalNetwork)
        assertFalse(direct.copy(host = "").usesLocalNetwork)
    }

    @Test
    fun `без сервера доступ к домашней сети не просим`() {
        assertFalse(StreamSettings().usesLocalNetwork)
    }
}
