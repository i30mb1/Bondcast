package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.SrtlaClient
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.thermal.ThermalMitigations
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Лестница разрешений в настоящем контроллере: кому она меняет кадр, кому нет и что бывает после обрыва. */
@OptIn(ExperimentalCoroutinesApi::class)
class LadderWiringTest {

    private val settings = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )
    private val mitigations = ThermalMitigations()

    /** Какие высоты кадра просили у движка. */
    private val asked = mutableListOf<Int>()
    private val connected = MutableStateFlow(false)
    private var bitrate = 0

    /** Сколько везёт сеть, кбит/с: на 150 автобитрейт уходит на дно. */
    private var netKbps = 150
    private var queueKbit = 0.0
    private var delivered = 1_000_000L

    private fun stats(): StreamStats {
        queueKbit += (bitrate + 200) / 5.0
        val sent = minOf(queueKbit, netKbps / 5.0)
        queueKbit -= sent
        delivered += (sent * 125).toLong()
        val rtt = 60 + (queueKbit * 1_000 / netKbps).toInt()
        return StreamStats(0, rtt, 0, 0, 0, rtt, 0, delivered, 0)
    }

    private fun TestScope.controller() = StreamController(
        settingsRepository = settings,
        srtlaClient = object : SrtlaClient {
            override val links = MutableStateFlow(emptyList<LinkInfo>())
            override val traffic = SessionTraffic()
            override suspend fun start(target: SrtlaTarget): Int = 1
            override suspend fun stop() = Unit
        },
        mitigations = mitigations,
        foreground = object : StreamForeground {
            override fun start() = Unit
            override fun stop() = Unit
        },
        engineFactory = {
            object : StreamEngine {
                override val lastError: Throwable? = null
                override suspend fun prepare(settings: StreamSettings) = Unit
                override suspend fun startStream(settings: StreamSettings) {
                    queueKbit = 0.0
                    connected.value = true
                }
                override suspend fun awaitDisconnect() {
                    connected.first { !it }
                }
                override suspend fun readStats(): StreamStats = stats()
                override suspend fun setVideoBitrate(kbps: Int) {
                    bitrate = kbps
                }
                override val liveResize = LiveResizeTract { height ->
                    asked += height
                    VideoSize(height * 16 / 9, height)
                }
                override fun availableCameras(): List<CameraOption> = emptyList()
                override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
                override suspend fun stopStream() = Unit
                override suspend fun release() = Unit
            }
        },
        dispatcher = StandardTestDispatcher(testScheduler),
        nowNanos = { 1_000_000_000_000L + testScheduler.currentTime * 1_000_000 },
    )

    /** Полминуты эфира с [saved] на слабой сети. */
    private fun onAir(saved: StreamSettings, then: TestScope.(StreamController) -> Unit = {}) = runTest {
        val controller = controller()
        settings.save(saved)
        runCurrent()
        controller.start()
        advanceTimeBy(30_000)
        try {
            then(controller)
        } finally {
            // иначе упавшая проверка оставит эфир идти, и тест не закончится никогда
            controller.stop()
            runCurrent()
        }
    }

    @Test
    fun `новичку на слабой сети кадр меньше`() = onAir(StreamSettings()) {
        assertEquals(720, asked.firstOrNull(), "$asked")
    }

    @Test
    fun `эксперт с нетронутым 1080p как новичок`() = onAir(StreamSettings(expertMode = true)) {
        assertEquals(720, asked.firstOrNull(), "$asked")
    }

    @Test
    fun `своё разрешение эксперта лестница не трогает`() = onAir(StreamSettings(expertMode = true, width = 1280, height = 720)) {
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `новичку с прежним разрешением эксперта кадр решает приложение`() =
        onAir(StreamSettings(width = 1280, height = 720)) {
            assertEquals(720, asked.firstOrNull(), "$asked")
        }

    @Test
    fun `без автобитрейта кадр полный и при малом битрейте`() {
        // нагрев урезал битрейт до 225: лестница пошла бы вниз, но без автобитрейта кадр не её дело
        mitigations.setBitrateCapFraction(0.05f)
        onAir(StreamSettings(expertMode = true, abrEnabled = false)) {
            assertEquals(225, bitrate)
            assertEquals(emptyList(), asked)
        }
    }

    @Test
    fun `после обрыва кадр снова полный и лестница с начала`() = onAir(StreamSettings()) { controller ->
        assertTrue(asked.isNotEmpty(), "$asked")
        val before = asked.size
        connected.value = false
        runCurrent()
        advanceTimeBy(10_000)
        assertIs<StreamPhase.Live>(controller.phase.value)
        // движок начал новое соединение с полного кадра: на той же слабой сети лестница снова спускается с 1080
        advanceTimeBy(20_000)
        assertEquals(720, asked.getOrNull(before), "$asked")
    }
}
