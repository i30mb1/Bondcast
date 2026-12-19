package n7.bondcast.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QrPayloadParserTest {

    private val parser = QrPayloadParserImpl()

    @Test
    fun parsesObsConnectInfo() {
        val result = parser.parse("obsws://192.168.1.50:4455/s3cretPass")
        assertEquals(QrPayload.ObsConnect("192.168.1.50", 4455, "s3cretPass"), result)
    }

    @Test
    fun parsesObsWithoutPassword() {
        val result = parser.parse("obsws://10.0.0.2:4455")
        assertEquals(QrPayload.ObsConnect("10.0.0.2", 4455, ""), result)
    }

    @Test
    fun obsPasswordIsPercentDecoded() {
        val result = parser.parse("obsws://10.0.0.2:4455/p%40ss%2Fword")
        assertEquals(QrPayload.ObsConnect("10.0.0.2", 4455, "p@ss/word"), result)
    }

    @Test
    fun obsWithoutPortIsUnknown() {
        assertTrue(parser.parse("obsws://10.0.0.2/pass") is QrPayload.Unknown)
    }

    @Test
    fun parsesBondcastFullConfig() {
        val raw = "bondcast://config?host=1.2.3.4&port=10080&name=phone&pass=abc&" +
            "bonding=1&srtlaHost=1.2.3.4&srtlaPort=5000&obsPort=4455&obsPass=xyz"
        val result = parser.parse(raw)
        assertEquals(
            QrPayload.ServerConfig(
                host = "1.2.3.4",
                port = 10080,
                streamName = "phone",
                passphrase = "abc",
                bonding = true,
                srtlaHost = "1.2.3.4",
                srtlaPort = 5000,
                obsPort = 4455,
                obsPassword = "xyz",
            ),
            result,
        )
    }

    @Test
    fun parsesBondcastPartialConfig() {
        val result = parser.parse("bondcast://config?host=10.0.0.9&bonding=false")
        assertEquals(
            QrPayload.ServerConfig(host = "10.0.0.9", bonding = false),
            result,
        )
    }

    @Test
    fun parsesTelemetryPasswordFromPanelQr() {
        // ровно то, что собирает server/stream/panel/server.js, плюс новый ключ
        val old = "bondcast://config?host=192.168.1.5&srtlaHost=192.168.1.5&srtlaPort=5000&port=10080&name=phone&bonding=1"
        val before = parser.parse(old) as QrPayload.ServerConfig
        assertEquals(null, before.telemetryPassword)
        assertEquals(before.copy(telemetryPassword = "k7m2 p&q"), parser.parse("$old&telemetry=k7m2%20p%26q"))
        assertEquals(before, parser.parse("$old&telemetry="))
    }

    @Test
    fun urlDecodesPasswordWithSpecialChars() {
        val result = parser.parse("bondcast://config?pass=p%40ss%20word%26")
        assertEquals("p@ss word&", (result as QrPayload.ServerConfig).passphrase)
    }

    @Test
    fun garbageIsUnknown() {
        assertTrue(parser.parse("just some text") is QrPayload.Unknown)
        assertTrue(parser.parse("https://example.com") is QrPayload.Unknown)
    }

    @Test
    fun `код с двумя адресами`() {
        // строка из bondcast-link.test.js: её делает панель
        val config = parser.parse(
            "bondcast://config?host=203.0.113.7&srtlaHost=203.0.113.7&srtlaPort=5000&port=10080&name=phone&bonding=1" +
                "&telemetry=k7m2pqrs&home=192.168.31.133,10.0.0.5",
        ) as QrPayload.ServerConfig
        assertEquals("203.0.113.7", config.host)
        assertEquals("203.0.113.7", config.srtlaHost)
        assertEquals("192.168.31.133,10.0.0.5", config.homeHost)
    }

    @Test
    fun `домашний код с внешним адресом настраивает так же как внешний с домашним`() {
        // обе строки из bondcast-link.test.js
        fun code(host: String, extra: String) =
            parser.parse("bondcast://config?host=$host&srtlaHost=$host&srtlaPort=5000&port=10080&name=phone&bonding=1&telemetry=k7m2pqrs&$extra")
        assertEquals(code("203.0.113.7", "home=192.168.31.133"), code("192.168.31.133", "outside=203.0.113.7"))
    }

    @Test
    fun `в старом коде домашнего адреса нет`() {
        val config = parser.parse("bondcast://config?host=1.2.3.4&port=10080&name=phone") as QrPayload.ServerConfig
        assertEquals(null, config.homeHost)
    }
}
