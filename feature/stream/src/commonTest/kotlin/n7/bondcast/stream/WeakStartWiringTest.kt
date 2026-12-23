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
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals

/** С какого битрейта настоящий контроллер начинает после обрыва. */
@OptIn(ExperimentalCoroutinesApi::class)
class WeakStartWiringTest {

    private val settings = SettingsRepository(
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        },
    )
    private val mitigations = ThermalMitigations()

    /** Первый битрейт каждого соединения. */
    private val starts = mutableListOf<Int>()
    private var fresh = false
    private val links = MutableStateFlow(listOf(cell(1)))
    private val connected = MutableStateFlow(false)
    private var bitrate = 0

    /** Сколько везёт сеть, кбит/с: меньше минимума автобитрейта или больше. */
    private var netKbps = 400
    private var queueKbit = 0.0
    private var delivered = 1_000_000L

    private fun stats(): StreamStats {
        queueKbit += (bitrate + 200) / 5.0
        val sent = minOf(queueKbit, netKbps / 5.0)
        queueKbit -= sent
        delivered += (sent * 125).toLong()
        links.value = links.value.map { it.copy(queueMs = (queueKbit * 1_000 / netKbps).toInt(), sendRateKbps = bitrate) }
        val rtt = 60 + (queueKbit * 1_000 / netKbps).toInt()
        return StreamStats(0, rtt, 0, 0, 0, rtt, 0, delivered, 0)
    }

    private fun TestScope.controller() = StreamController(
        settingsRepository = settings,
        srtlaClient = object : SrtlaClient {
            override val links = this@WeakStartWiringTest.links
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
                    fresh = true
                    connected.value = true
                }
                override suspend fun awaitDisconnect() {
                    connected.first { !it }
                }
                override suspend fun readStats(): StreamStats = stats()
                override suspend fun setVideoBitrate(kbps: Int) {
                    bitrate = kbps
                    if (fresh) starts += kbps
                    fresh = false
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

    /** Полминуты эфира, обрыв и новое соединение. */
    private fun startsAfterBreak(betweenLinks: List<LinkInfo>? = null): List<Int> {
        runTest {
            val controller = controller()
            settings.save(StreamSettings())
            runCurrent()
            controller.start()
            advanceTimeBy(30_000)
            betweenLinks?.let { links.value = it }
            connected.value = false
            runCurrent()
            advanceTimeBy(10_000)
            controller.stop()
            runCurrent()
        }
        return starts
    }

    @Test
    fun `на слабой сети второе соединение с 800`() = assertEquals(listOf(1_500, 800), startsAfterBreak())

    @Test
    fun `на хорошей сети оба с 1500`() {
        netKbps = 5_000
        assertEquals(listOf(1_500, 1_500), startsAfterBreak())
    }

    @Test
    fun `сеть сменилась и начало прежнее`() = assertEquals(listOf(1_500, 1_500), startsAfterBreak(listOf(cell(2))))

    private fun cell(id: Int) = LinkInfo(id, Transport.CELLULAR, RegState.ACTIVE, alive = true, sendRateKbps = 0, queueMs = 0, inFlight = 0, window = 20)
}
