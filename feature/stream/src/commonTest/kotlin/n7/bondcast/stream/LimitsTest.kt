package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
import n7.bondcast.settings.forAir
import n7.bondcast.thermal.ThermalMitigations
import n7.srtla.abr.QUALITY_EXTRA_MAX
import kotlin.test.Test
import kotlin.test.assertEquals

/** Пределы в окне «Связь» и что из них доходит до кодера. */
@OptIn(ExperimentalCoroutinesApi::class)
class LimitsTest {

    private val settings = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )

    private val started = mutableListOf<StreamSettings>()
    private val limits = mutableListOf<Int?>()
    private val bitrates = mutableListOf<Int>()
    private val extras = mutableListOf<Double>()

    /** На iPhone он свой. */
    private val autoTop = StreamSettings().forAir().videoBitrateKbps

    private fun TestScope.controller() = StreamController(
        settingsRepository = settings,
        srtlaClient = object : SrtlaClient {
            override val links = MutableStateFlow(emptyList<LinkInfo>())
            override val traffic = SessionTraffic()
            override suspend fun start(target: SrtlaTarget): Int = 1
            override suspend fun stop() = Unit
        },
        mitigations = ThermalMitigations(),
        foreground = object : StreamForeground {
            override fun start() = Unit
            override fun stop() = Unit
        },
        engineFactory = {
            object : StreamEngine {
                override val lastError: Throwable? = null
                override suspend fun prepare(settings: StreamSettings) = Unit
                override suspend fun startStream(settings: StreamSettings) {
                    started += settings
                }
                override suspend fun awaitDisconnect() = awaitCancellation()
                override suspend fun readStats(): StreamStats? = null
                override suspend fun setVideoBitrate(kbps: Int) {
                    bitrates += kbps
                }
                override suspend fun limitVideoBitrate(kbps: Int?) {
                    limits += kbps
                }
                override suspend fun setQualityExtra(share: Double) {
                    extras += share
                }
                override fun availableCameras(): List<CameraOption> = emptyList()
                override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
                override suspend fun stopStream() = Unit
                override suspend fun release() = Unit
            }
        },
        dispatcher = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun `плюс прибавляет к числу из настроек а не к прежнему`() = runTest {
        val controller = controller()
        settings.save(StreamSettings(expertMode = true, bitrateChosen = true))
        runCurrent()
        assertEquals(4_500, controller.maxBitrateKbps.value)
        settings.save(StreamSettings(expertMode = true, videoBitrateKbps = 8_000, latencyMs = 2_000, minVideoBitrateKbps = 1_500))
        runCurrent()
        assertEquals(8_000, controller.maxBitrateKbps.value)
        assertEquals(2_000, controller.latencyMs.value)
        assertEquals(1_500, controller.minBitrateKbps.value)

        controller.setMaxBitrate(controller.maxBitrateKbps.value + 500)
        runCurrent()
        assertEquals(8_500, settings.settings.first().videoBitrateKbps)
    }

    @Test
    fun `частые нажатия не теряются`() = runTest {
        val controller = controller()
        settings.save(StreamSettings(expertMode = true, bitrateChosen = true))
        runCurrent()
        repeat(4) { controller.setMaxBitrate(controller.maxBitrateKbps.value + 500) }
        runCurrent()
        assertEquals(6_500, controller.maxBitrateKbps.value)
        assertEquals(6_500, settings.settings.first().videoBitrateKbps)
    }

    @Test
    fun `новичок видит автоматические а с экспертом возвращаются свои`() = runTest {
        val controller = controller()
        settings.save(StreamSettings(expertMode = false, videoBitrateKbps = 9_000))
        runCurrent()
        assertEquals(autoTop, controller.maxBitrateKbps.value)
        settings.save(StreamSettings(expertMode = true, videoBitrateKbps = 9_000))
        runCurrent()
        assertEquals(9_000, controller.maxBitrateKbps.value)
    }

    /** Секунда эфира с [saved]. */
    private fun onAir(saved: StreamSettings, then: TestScope.(StreamController) -> Unit = {}) = runTest {
        val controller = controller()
        settings.save(saved)
        runCurrent()
        controller.start()
        advanceTimeBy(1_000)
        try {
            then(controller)
        } finally {
            // иначе упавшая проверка оставит эфир идти, и тест не закончится никогда
            controller.stop()
            runCurrent()
        }
    }

    @Test
    fun `новичку кодер даёт с запасом и начинает с малого`() = onAir(StreamSettings()) {
        assertEquals(autoTop, started.single().videoBitrateKbps)
        assertEquals(1_500, started.single().startBitrateKbps)
        assertEquals(1_500, bitrates.first())
        assertEquals(listOf<Int?>(null), limits)
    }

    @Test
    fun `предел эксперта доходит до кодера и меняется на ходу`() = onAir(StreamSettings(expertMode = true, videoBitrateKbps = 6_000)) {
        assertEquals(listOf<Int?>(6_000), limits)
        it.setMaxBitrate(6_500)
        advanceTimeBy(1_000)
        assertEquals(listOf<Int?>(6_000, 6_500), limits)
    }

    @Test
    fun `без автобитрейта кодеру ровно заданное с первого кадра`() =
        onAir(StreamSettings(expertMode = true, videoBitrateKbps = 6_000, abrEnabled = false)) {
            assertEquals(6_000, started.single().startBitrateKbps)
            assertEquals(listOf(6_000), bitrates)
            assertEquals(listOf<Int?>(6_000), limits)
        }

    @Test
    fun `нетронутые 4500 эксперта не предел а умолчание`() = onAir(StreamSettings(expertMode = true)) {
        assertEquals(autoTop, started.single().videoBitrateKbps)
        assertEquals(autoTop, it.maxBitrateKbps.value)
        assertEquals(listOf<Int?>(null), limits)
        // нажал — и с этого мгновения число его
        it.setMaxBitrate(autoTop - 500)
        advanceTimeBy(1_000)
        assertEquals(listOf<Int?>(null, autoTop - 500), limits)
    }

    @Test
    fun `надбавку решает автобитрейт а без него она полная`() {
        onAir(StreamSettings()) { assertEquals(setOf(0.0), extras.toSet()) }
        extras.clear()
        onAir(StreamSettings(expertMode = true, abrEnabled = false)) { assertEquals(setOf(QUALITY_EXTRA_MAX), extras.toSet()) }
    }

    @Test
    fun `выбранные 4500 эксперта твёрдые`() = onAir(StreamSettings(expertMode = true, bitrateChosen = true)) {
        assertEquals(4_500, started.single().videoBitrateKbps)
        assertEquals(listOf<Int?>(4_500), limits)
    }

    @Test
    fun `автобитрейт выключили и потолок автоматики не стал битрейтом`() = onAir(StreamSettings(expertMode = true)) {
        it.setAbrEnabled(false)
        advanceTimeBy(1_000)
        assertEquals(4_500, it.maxBitrateKbps.value)
        assertEquals(4_500, bitrates.last())
        it.setAbrEnabled(true)
        advanceTimeBy(1_000)
        assertEquals(autoTop, it.maxBitrateKbps.value)
    }
}
