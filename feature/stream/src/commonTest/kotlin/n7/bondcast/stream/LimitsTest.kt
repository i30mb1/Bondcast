package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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

/** Пределы в окне «Связь», пока эфира нет. */
@OptIn(ExperimentalCoroutinesApi::class)
class LimitsTest {

    private val settings = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )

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
                override suspend fun startStream(settings: StreamSettings) = Unit
                override suspend fun awaitDisconnect() = Unit
                override suspend fun readStats(): StreamStats? = null
                override suspend fun setVideoBitrate(kbps: Int) = Unit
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
        settings.save(StreamSettings(expertMode = true))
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
        settings.save(StreamSettings(expertMode = true))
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
        assertEquals(4_500, controller.maxBitrateKbps.value)
        settings.save(StreamSettings(expertMode = true, videoBitrateKbps = 9_000))
        runCurrent()
        assertEquals(9_000, controller.maxBitrateKbps.value)
    }
}
