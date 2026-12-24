package n7.bondcast.telemetry

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import n7.bondcast.logging.readText
import n7.bondcast.logging.writeText
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.stream.StreamLimits
import n7.bondcast.stream.StreamPhase
import n7.bondcast.thermal.ThermalMonitor
import n7.bondcast.thermal.ThermalState
import n7.srtla.scheduler.Transport
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryImplTest {

    private val dir = Path(SystemTemporaryDirectory, "telemetry-test-${Random.nextLong().toULong()}")
    private val server = FakeServer()
    private val settings = MutableStateFlow(testSettings)
    private val heat = MutableStateFlow(ThermalState(0, 0.5f, 30f))
    private val cellular = MutableStateFlow<CellularGeneration?>(CellularGeneration.G4)

    private var files: TelemetryFiles? = null

    @AfterTest
    fun cleanup() {
        // Windows не удаляет открытый файл
        files?.end()
        if (!SystemFileSystem.exists(dir)) return
        SystemFileSystem.list(dir).forEach { SystemFileSystem.delete(it) }
        SystemFileSystem.delete(dir)
    }

    /** Сервер с правилами из docs/telemetry.md. */
    private class FakeServer : TelemetryApi {
        val files = HashMap<String, String>()
        val requests = ArrayList<Pair<TelemetryServer, Int>>()
        var password = "k7m2pqrs"
        var maxBody = 256 * 1024

        /** Что случится вместо обычного ответа: null — ничего. */
        var trouble: suspend (append: () -> Unit) -> SendResult? = { null }

        override suspend fun send(
            server: TelemetryServer,
            session: String,
            offset: Long,
            body: ByteArray,
            timeoutMs: Long,
        ): SendResult {
            requests += server to body.size
            assertTrue(body.isNotEmpty() && body.last() == '\n'.code.toByte(), "кусок не по границе строки")
            return trouble { append(session, offset, body) } ?: when {
                server.password != password -> SendResult.WrongPassword
                body.size > maxBody -> SendResult.Refused
                else -> append(session, offset, body)
            }
        }

        private fun append(session: String, offset: Long, body: ByteArray): SendResult {
            val have = files[session].orEmpty()
            val size = have.encodeToByteArray().size.toLong()
            return when {
                offset + body.size <= size -> SendResult.Received(size, matched = true)
                offset != size -> SendResult.Received(size, matched = false)
                else -> {
                    files[session] = have + body.decodeToString()
                    SendResult.Received(size + body.size, matched = true)
                }
            }
        }

        override suspend fun ping(server: TelemetryServer): TelemetryCheck = TelemetryCheck.OK
    }

    private fun TestScope.telemetry(maxBytes: Long = 200L * 1024 * 1024) = TelemetryImpl(
        settings = settings,
        files = TelemetryFiles(dir, maxBytes).also { files = it },
        api = server,
        app = testApp,
        thermal = object : ThermalMonitor {
            override fun states() = heat
        },
        power = { flowOf(PowerState(81, false)) },
        cellular = { cellular },
        now = { START + testScheduler.currentTime },
        context = backgroundScope.coroutineContext,
    ).also { runCurrent() }

    private fun TestScope.live(telemetry: Telemetry, seconds: Int, settings: StreamSettings = testSettings) {
        telemetry.onSessionStart(settings)
        telemetry.onPhase(StreamPhase.Connecting)
        telemetry.onPhase(StreamPhase.Live(0))
        telemetry.onBitrate(0, 3600, "start")
        seconds(telemetry, seconds)
    }

    private fun TestScope.seconds(telemetry: Telemetry, count: Int, rtt: Int = 48) = repeat(count) {
        advanceTimeBy(1_000)
        telemetry.onSecond(testSecond(rtt))
        runCurrent()
    }

    private fun phoneFiles() = SystemFileSystem.list(dir).map { it.name }

    private fun text(name: String = phoneFiles().single()) = Path(dir, name).readText()

    private fun leftover(id: String, text: String) {
        SystemFileSystem.createDirectories(dir)
        Path(dir, "$id.jsonl").writeText(text)
    }

    @Test
    fun `эфир доезжает целиком и с телефона удаляется`() = runTest {
        val telemetry = telemetry()
        live(telemetry, seconds = 5)
        val onPhone = text()
        telemetry.onSessionEnd()
        runCurrent()

        val (id, received) = server.files.entries.single()
        assertEquals(onPhone + endLine(START + 5_000) + "\n", received)
        assertTrue(Regex("[a-z0-9-]{8,40}").matches(id))
        assertEquals(listOf("meta", "e", "e", "e", "s", "s", "s", "s", "s", "e"), received.trim().lines().map { it.substring(6).substringBefore('"') })
        assertEquals(emptyList(), phoneFiles())
        assertEquals(0, telemetry.status.value.pendingBytes)
        assertTrue(telemetry.status.value.delivered)
        assertEquals(TelemetryAddress("stream.example.org", 5001), server.requests.first().first.address)
    }

    @Test
    fun `поколение сотовой меняется посреди эфира`() = runTest {
        val telemetry = telemetry()
        telemetry.onSessionStart(testSettings)
        fun second() {
            runCurrent()
            telemetry.onSecond(testSecond(links = listOf(testLink(2).copy(transport = Transport.CELLULAR))))
            runCurrent()
        }
        second()
        cellular.value = CellularGeneration.G3
        second()
        cellular.value = null
        second()

        val seconds = text().trim().lines().filter { it.startsWith("""{"k":"s"""") }
        assertEquals(listOf("4G", "3G", null), seconds.map { Regex(""""g":"(\w+)"""").find(it)?.groupValues?.get(1) })
    }

    @Test
    fun `без бондинга адрес — сервер эфира и порт приёма`() = runTest {
        settings.value = testSettings.copy(bondingEnabled = false)
        val telemetry = telemetry()
        live(telemetry, seconds = 1, settings.value)
        telemetry.onSessionEnd()
        runCurrent()

        assertEquals(TelemetryAddress("192.168.1.5", 5000), server.requests.first().first.address)
    }

    @Test
    fun `в эфире при запасе уходит понемногу`() = runTest {
        val telemetry = telemetry()
        live(telemetry, seconds = 9)
        assertEquals(0, server.requests.size, "разгон в начале эфира")
        seconds(telemetry, 51)

        val received = server.files.values.single()
        assertTrue(text().startsWith(received))
        assertTrue(received.length > text().length * 3 / 4, "${received.length} из ${text().length}")
        assertTrue(server.requests.size in 5..11, "запросов ${server.requests.size}")
    }

    @Test
    fun `на плохой сети в эфире только копим`() = runTest {
        val telemetry = telemetry()
        live(telemetry, seconds = 5)
        repeat(20) {
            telemetry.onBitrate(3600, 3000, "down:rtt")
            seconds(telemetry, 6)
        }
        telemetry.onPhase(StreamPhase.Retrying(1, "обрыв"))
        repeat(60) {
            advanceTimeBy(1_000)
            telemetry.onSecond(emptySecond)
            runCurrent()
        }

        assertEquals(0, server.requests.size)
        assertEquals(text().encodeToByteArray().size.toLong(), telemetry.status.value.pendingBytes)
    }

    @Test
    fun `часть файла уже на сервере — продолжаем с неё`() = runTest {
        val full = (1..20_000).joinToString("") { "{\"k\":\"s\",\"t\":$it}\n" }
        leftover("20261218-old", full)
        server.files["20261218-old"] = full.take(200_000).substringBeforeLast('\n') + "\n"

        telemetry()

        assertEquals(full, server.files["20261218-old"])
        assertEquals(emptyList(), phoneFiles())
        // проба и остаток, а не весь файл заново
        assertTrue(server.requests.sumOf { it.second } < full.length - 190_000, "${server.requests.map { it.second }}")
    }

    @Test
    fun `сервер забыл файл — шлём с начала`() = runTest {
        val telemetry = telemetry()
        live(telemetry, seconds = 60)
        assertTrue(server.files.isNotEmpty())
        server.files.clear()
        telemetry.onSessionEnd()
        runCurrent()

        assertEquals(64 + 1, server.files.values.single().trim().lines().size)
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `ответ потерялся — повтор ничего не дублирует`() = runTest {
        val full = (1..1_000).joinToString("") { "{\"k\":\"s\",\"t\":$it}\n" }
        leftover("20261218-old", full)
        var lost = 0
        server.trouble = { append ->
            if (lost++ % 2 == 0) {
                append()
                SendResult.Failed
            } else {
                null
            }
        }

        telemetry()
        advanceTimeBy(300_000)

        assertEquals(full, server.files["20261218-old"])
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `при обрывах паузы растут а файл остаётся`() = runTest {
        leftover("20261218-old", "{}\n")
        server.trouble = { SendResult.Failed }
        telemetry()
        advanceTimeBy(60_000)
        // 0, 5, 15, 35 с
        assertEquals(4, server.requests.size)
        advanceTimeBy(3_600_000)
        assertTrue(server.requests.size < 20, "${server.requests.size}")
        assertEquals(listOf("20261218-old.jsonl"), phoneFiles())

        server.trouble = { null }
        advanceTimeBy(600_000)
        assertEquals("{}\n", server.files["20261218-old"])
    }

    @Test
    fun `файл убитого приложения досылается без огрызка последней строки`() = runTest {
        leftover("20261218-killed", "{\"k\":\"meta\"}\n{\"k\":\"s\"}\n{\"k\":\"s\",\"t\":17")

        telemetry()

        assertEquals("{\"k\":\"meta\"}\n{\"k\":\"s\"}\n", server.files["20261218-killed"])
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `неверный пароль — не шлём до смены настроек`() = runTest {
        server.password = "другой"
        val telemetry = telemetry()
        live(telemetry, seconds = 60)
        telemetry.onSessionEnd()
        advanceTimeBy(3_600_000)

        assertEquals(1, server.requests.size)
        assertTrue(telemetry.status.value.wrongPassword)
        assertEquals(1, phoneFiles().size)

        settings.value = testSettings.copy(telemetryPassword = "другой")
        runCurrent()
        assertFalse(telemetry.status.value.wrongPassword)
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `удачная проверка шлёт сразу а не ждёт паузы повторов`() = runTest {
        leftover("20261219-100000-aaaaaa", "{\"k\":\"meta\"}\n")
        server.trouble = { SendResult.Failed }
        val telemetry = telemetry()
        advanceTimeBy(3_600_000)
        server.trouble = { null }
        advanceTimeBy(1)
        assertEquals(1, phoneFiles().size)

        assertEquals(TelemetryCheck.OK, telemetry.check(testSettings))
        runCurrent()
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `выключено — ни файлов ни запросов`() = runTest {
        settings.value = testSettings.copy(telemetryEnabled = false)
        leftover("20261218-old", "{}\n")
        val telemetry = telemetry()
        live(telemetry, seconds = 60)
        telemetry.onSessionEnd()
        advanceTimeBy(600_000)

        assertEquals(listOf("20261218-old.jsonl"), phoneFiles())
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `выключили посреди эфира — всё прекращается сразу`() = runTest {
        var started = 0
        var cancelled = 0
        server.trouble = {
            started++
            try {
                awaitCancellation()
            } finally {
                cancelled++
            }
        }
        val telemetry = telemetry()
        live(telemetry, seconds = 20)
        assertEquals(1, started)

        settings.value = testSettings.copy(telemetryEnabled = false)
        runCurrent()
        assertEquals(1, cancelled, "начатый запрос не оборвался")
        val before = text()
        seconds(telemetry, 30)
        assertEquals(before, text())
        assertEquals(1, started)

        // включили обратно в том же эфире — пишем новый файл
        settings.value = testSettings
        runCurrent()
        seconds(telemetry, 1)
        assertEquals(2, phoneFiles().size)
        assertContains(text(phoneFiles().max()), "\"ph\":\"live\"")
    }

    @Test
    fun `начался эфир — отправка старых файлов уступает ему сеть`() = runTest {
        leftover("20261218-old", "{}\n")
        server.trouble = { awaitCancellation() }
        val telemetry = telemetry()
        assertEquals(1, server.requests.size)
        server.trouble = { null }

        live(telemetry, seconds = 60)
        assertFalse("20261218-old" in server.files)
        telemetry.onSessionEnd()
        runCurrent()
        assertEquals(2, server.files.size)
        assertEquals(emptyList(), phoneFiles())
    }

    @Test
    fun `Twitch напрямую — своего сервера нет и писать некому`() = runTest {
        settings.value = testSettings.copy(twitchDirectEnabled = true)
        val telemetry = telemetry()
        live(telemetry, seconds = 60, settings.value)
        telemetry.onSessionEnd()
        runCurrent()

        assertEquals(emptyList(), phoneFiles())
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `сервер просит куски меньше`() = runTest {
        val full = (1..20_000).joinToString("") { "{\"k\":\"s\",\"t\":$it}\n" }
        leftover("20261218-old", full)
        server.maxBody = 10_000

        telemetry()

        assertEquals(full, server.files["20261218-old"])
    }

    @Test
    fun `файл который сервер не берёт не мешает остальным`() = runTest {
        leftover("20261217-bad", "{\"bad\":1}\n")
        leftover("20261218-good", "{\"good\":1}\n")
        server.trouble = { if (server.requests.last().second == 10) SendResult.Refused else null }

        telemetry()
        advanceTimeBy(60_000)

        assertEquals(setOf("20261218-good"), server.files.keys)
        assertEquals(listOf("20261217-bad.jsonl"), phoneFiles())
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `в файле нет паролей адресов и имени потока`() = runTest {
        val secret = testSettings.copy(
            streamName = "ulica",
            passphrase = "srt-secret-1",
            twitchStreamKey = "live_1_abcdefghij",
            obsPassword = "obs-secret-1",
            obsHost = "obs.local",
        )
        settings.value = secret
        val telemetry = telemetry()
        telemetry.onSessionStart(secret)
        val error = "srt://192.168.1.5:10080?streamid=#!::r=live/ulica stream.example.org:5001 [fd00::1]:5000 " +
            "srt-secret-1 live_1_abcdefghij obs-secret-1 obs.local k7m2pqrs ulica"
        telemetry.onPhase(StreamPhase.Retrying(1, error))
        telemetry.onLinks(listOf(testLink(1)))
        telemetry.onLimits(StreamLimits(5000, 800, 1000, true))
        heat.value = ThermalState(2, 0.7f, 40f)
        seconds(telemetry, 3)
        heat.value = ThermalState(3, 0.9f, 41f)
        seconds(telemetry, 1)

        val text = text()
        for (word in listOf("ulica", "192.168", "example", "fd00", "secret", "live_1", "obs.local", "k7m2pqrs")) {
            assertFalse(text.contains(word, ignoreCase = true), "в файл попало $word")
        }
        assertContains(text, "\"e\":\"limits\"")
        assertContains(text, "\"e\":\"link_up\"")
        assertContains(text, "\"e\":\"thermal\",\"th\":3")
        assertContains(text, "\"ba\":81")
    }

    @Test
    fun `место кончилось — первыми уходят старые файлы а не этот эфир`() = runTest {
        leftover("20261217-old", "x".repeat(10_000) + "\n")
        leftover("20261218-old", "x".repeat(10_000) + "\n")
        server.trouble = { SendResult.Failed }
        val telemetry = telemetry(maxBytes = 25_000)
        live(telemetry, seconds = 30)
        assertFalse("20261217-old.jsonl" in phoneFiles())
        assertTrue("20261218-old.jsonl" in phoneFiles())
        seconds(telemetry, 300)

        assertEquals(1, phoneFiles().size)
        assertTrue(text().length <= 25_000)
    }

    private companion object {
        const val START = 1797680101123
    }
}
