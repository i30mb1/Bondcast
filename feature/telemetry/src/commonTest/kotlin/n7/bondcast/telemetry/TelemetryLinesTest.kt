package n7.bondcast.telemetry

import n7.bondcast.stream.StreamLimits
import n7.bondcast.stream.StreamPhase
import n7.bondcast.stream.VideoSize
import n7.bondcast.thermal.ThermalState
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Эталоны — примеры из docs/telemetry.md: их же читает сервер. */
class TelemetryLinesTest {

    private val cleaner = TextCleaner(testSettings)

    @Test
    fun `первая строка как в описании формата`() = assertEquals(
        """{"k":"meta","v":1,"t":0,"app":"1.0.6","code":12,"debug":true,"os":"android","osv":"16","model":"A024","stream":"9f86d081","bonding":true,"direct":false,"abr":true,"max":4500,"min":800,"latency":1000,"w":1920,"h":1080,"fps":24,"codec":"H265"}"""
            .replace(""""v":1,"t":0""", """"t":0,"v":1"""),
        metaLine(0, testApp, testSettings),
    )

    @Test
    fun `секунда эфира как в описании формата`() = assertEquals(
        """{"k":"s","t":0,"ph":"live","br":3600,"snd":3710,"rtt":48,"rttx":80,"buf":110,"bufx":300,"bw":9000,"dl":123456,"lost":10,"ret":12,"drop":0,"enc":35,"q":12,"qx":40,"in":3820,"th":1,"hr":0.62,"bt":37.5,"ba":81,"ch":false,"links":[{"id":1,"n":"WIFI","r":"ACTIVE","a":true,"kb":2100,"q":8,"fl":14,"w":20000}]}""",
        secondLine(0, StreamPhase.Live(0), testSecond(links = listOf(testLink(1))), ThermalState(1, 0.6217f, 37.5f), PowerState(81, false)),
    )

    @Test
    fun `домашний линк помечен`() {
        val line = secondLine(0, StreamPhase.Live(0), testSecond(links = listOf(testLink(1).copy(home = true))), heat = null, power = null)
        assertTrue(""""w":20000,"hm":true}""" in line, line)
    }

    @Test
    fun `поколение пишем только у сотовой`() {
        val links = listOf(testLink(1), testLink(2).copy(transport = Transport.CELLULAR))
        val line = secondLine(0, StreamPhase.Live(0), testSecond(links = links), heat = null, power = null, CellularGeneration.G3)
        assertEquals(1, line.split(""""g":""").size - 1, line)
        assertTrue(line.endsWith(""""w":20000,"g":"3G"}]}"""), line)
    }

    @Test
    fun `доставлено это подтверждённое сервером без выброшенного`() {
        val second = testSecond()
        val stats = testStats().copy(pktDropTotal = 900, confirmedBytesTotal = 654_321)
        val line = secondLine(0, StreamPhase.Live(0), second.copy(stats = stats), heat = null, power = null)
        assertTrue(""""dl":654321,""" in line, line)
    }

    @Test
    fun `видно что голос пропущен вперёд`() {
        val second = testSecond().copy(stats = testStats().copy(audioKbps = 48), stillPercent = 60)
        val line = secondLine(0, StreamPhase.Live(0), second, heat = null, power = null)
        assertTrue(""""qx":40,"in":3820,"au":48,"st":60""" in line, line)
    }

    @Test
    fun `настоящая частота кадров рядом с заданной`() {
        val second = testSecond().copy(stats = testStats().copy(videoFps = 30))
        val line = secondLine(0, StreamPhase.Live(0), second, heat = null, power = null)
        assertTrue(""""in":3820,"fps":30""" in line, line)
        assertTrue("\"fps\"" !in secondLine(0, StreamPhase.Live(0), testSecond(), heat = null, power = null))
    }

    @Test
    fun `настоящий размер кадра рядом с частотой`() {
        val second = testSecond().copy(stats = testStats().copy(videoFps = 24, videoSize = VideoSize(1280, 720)))
        val line = secondLine(0, StreamPhase.Live(0), second, heat = null, power = null)
        assertTrue(""""fps":24,"w":1280,"h":720""" in line, line)
        assertTrue("\"h\"" !in secondLine(0, StreamPhase.Live(0), testSecond(), heat = null, power = null))
    }

    @Test
    fun `чего не знаем — того в строке нет`() = assertEquals(
        """{"k":"s","t":5,"ph":"retry"}""",
        secondLine(5, StreamPhase.Retrying(1, null), emptySecond, heat = null, power = null),
    )

    @Test
    fun `события`() {
        assertEquals("""{"k":"e","t":1,"e":"phase","ph":"live"}""", phaseLine(1, StreamPhase.Live(9), cleaner))
        assertEquals(
            """{"k":"e","t":1,"e":"phase","ph":"retry","attempt":2,"m":"нет ответа от ***"}""",
            phaseLine(1, StreamPhase.Retrying(2, "нет ответа от 10.0.0.1:5000"), cleaner),
        )
        assertEquals("""{"k":"e","t":1,"e":"abr","from":3000,"to":2000,"m":"down:loss=12%"}""", bitrateLine(1, 3000, 2000, "down:loss=12%"))
        assertEquals("""{"k":"e","t":1,"e":"link_up","id":3,"n":"WIFI"}""", linkLine(1, LinkChange("link_up", testLink(3))))
        assertEquals("""{"k":"e","t":1,"e":"thermal","th":3}""", heatLine(1, 3))
        assertEquals(
            """{"k":"e","t":1,"e":"limits","max":6000,"min":800,"latency":1500,"abr":true}""",
            limitsLine(1, StreamLimits(6000, 800, 1500, true)),
        )
        assertEquals(
            """{"k":"e","t":1,"e":"res","from":1080,"to":720,"w":1280,"h":720,"m":"down"}""",
            resizeLine(1, VideoSize(1920, 1080), VideoSize(1280, 720), "down"),
        )
        assertEquals("""{"k":"e","t":1,"e":"end"}""", endLine(1))
    }

    @Test
    fun `имя потока уходит отпечатком`() {
        // посчитано на python: hashlib.sha256(...).hexdigest()[:8]
        assertEquals("9f86d081", streamHash("test"))
        assertEquals("0d2cdafb", streamHash("улица"))
    }

    @Test
    fun `подпись сходится с посчитанной на python`() {
        // hmac.new(пароль, b"v1\n<session>\n<offset>\n<time>\n" + тело, sha256)
        assertEquals(
            "9cdd04e20cde731409e84cbd4e844035095af7b79be815b3d16552daa38726bb",
            telemetrySign(
                "k7m2-пароль",
                "20261219-113501-k3f9ab",
                1234,
                1797680101123,
                "{\"k\":\"e\",\"t\":1,\"e\":\"end\",\"m\":\"связь\"}\n".encodeToByteArray(),
            ),
        )
        assertEquals(
            "39ffc840fe9c31dca21c7f7fa8ae02f83e78b3d35279193bd006302284cfb796",
            telemetrySign("secret", "ping-check", 0, 1797680101123, ByteArray(0)),
        )
    }

    @Test
    fun `id эфира подходит серверу и начинается с даты`() {
        val id = sessionId(1797680101123)
        assertEquals(true, Regex("20261219-113501-[a-z0-9]{6}").matches(id), id)
    }
}
