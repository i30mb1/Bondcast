package n7.bondcast.stream

import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.StreamSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class StreamEngineWithHomeAddressTest {

    private val settings = StreamSettings(host = "203.0.113.7", port = 10081, homeHost = "192.168.31.133", telemetryPassword = "k7m2pqrs")

    private var home: String? = "192.168.31.133"
    private var asked = 0
    private var forgotten = 0
    private val failed = ArrayList<String?>()
    private var broken = false
    private val started = ArrayList<Pair<String, Int>>()

    private val engine = StreamEngineWithHomeAddress(
        object : StreamEngine {
            override val lastError: Throwable? = null
            override suspend fun prepare(settings: StreamSettings) = Unit
            override suspend fun startStream(settings: StreamSettings) {
                started += settings.host to settings.port
                if (broken) error("не отвечает")
            }
            override suspend fun awaitDisconnect() = Unit
            override suspend fun readStats(): StreamStats? = null
            override suspend fun setVideoBitrate(kbps: Int) = Unit
            override fun availableCameras(): List<CameraOption> = emptyList()
            override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
            override suspend fun stopStream() = Unit
            override suspend fun release() = Unit
        },
        object : HomeRoute {
            override suspend fun hostFor(server: HomeServer): String? = home.also { asked++ }
            override fun failed(host: String?) {
                failed += host
            }
            override fun forget() {
                forgotten++
            }
        },
    )

    @Test
    fun `SRT дома идёт на домашний адрес а на улице на внешний`() = runTest {
        engine.startStream(settings)
        home = null
        engine.startStream(settings)
        assertEquals(listOf("192.168.31.133" to 10080, "203.0.113.7" to 10081), started)
    }

    @Test
    fun `после обрыва и неудачи адрес выбирается заново`() = runTest {
        engine.startStream(settings)
        engine.awaitDisconnect()
        assertEquals(1, forgotten)
        broken = true
        assertFails { engine.startStream(settings) }
        home = null
        assertFails { engine.startStream(settings) }
        assertEquals(listOf<String?>("192.168.31.133", null), failed)
    }

    @Test
    fun `дома отвечает а эфир не принимает и третья попытка идёт наружу`() = runTest {
        broken = true
        repeat(4) { assertFails { engine.startStream(settings) } }
        assertEquals(listOf("192.168.31.133", "192.168.31.133", "203.0.113.7", "192.168.31.133"), started.map { it.first })
    }

    @Test
    fun `бондинг Twitch и один адрес идут мимо`() = runTest {
        // с бондингом сюда приходит вход на самом телефоне — его подменять нельзя
        engine.startStream(settings.copy(host = "127.0.0.1", bondingEnabled = true, srtlaHost = "203.0.113.7"))
        engine.startStream(settings.copy(twitchDirectEnabled = true))
        engine.startStream(settings.copy(homeHost = ""))
        assertEquals(0, asked)
        assertEquals("127.0.0.1", started.first().first)
    }
}
