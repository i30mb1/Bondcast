package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Что контроллер рассказывает наблюдателю. Время настоящее: опрос идёт раз в 200 мс. */
class StreamObserverTest {

    private val events = Channel<Any>(Channel.UNLIMITED)
    private val disconnected = CompletableDeferred<Unit>()
    private var started = 0

    private val engine = object : StreamEngine {
        override val lastError: Throwable = IllegalStateException("сеть пропала")
        override suspend fun prepare(settings: StreamSettings) = Unit
        override suspend fun startStream(settings: StreamSettings) {
            started++
        }
        override suspend fun awaitDisconnect() = disconnected.await()
        private var reads = 0
        override suspend fun readStats(): StreamStats {
            reads++
            return StreamStats(
                sendRateKbps = 1000,
                // каждый пятый замер — скачок: его видно только в максимуме
                rttMs = if (reads % 5 == 0) 90 else 40,
                pktLossTotal = 0,
                pktRetransTotal = 0,
                pktDropTotal = 0,
                sndBufferMs = -5,
                bandwidthKbps = 5000,
                confirmedBytesTotal = reads * 25_000L,
                encoderLagMs = 0,
            )
        }
        override suspend fun setVideoBitrate(kbps: Int) = Unit
        override fun availableCameras(): List<CameraOption> = emptyList()
        override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
        override suspend fun stopStream() = Unit
        override suspend fun release() = Unit
    }

    private val observer = object : StreamObserver {
        override fun onSessionStart(settings: StreamSettings) = put("start")
        override fun onPhase(phase: StreamPhase) = put(phase)
        override fun onSecond(second: StreamSecond) = put(second)
        override fun onLinks(links: List<LinkInfo>) = put(links)
        override fun onBitrate(fromKbps: Int, toKbps: Int, reason: String) = put(Triple(fromKbps, toKbps, reason))
        override fun onLimits(limits: StreamLimits) = put(limits)
        override fun onSessionEnd() = put("end")

        private fun put(event: Any) {
            events.trySend(event)
            // эфир обязан пережить и такого наблюдателя
            error("наблюдатель сломан")
        }
    }

    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private suspend inline fun <reified T> next(crossinline match: (T) -> Boolean = { true }): T = withTimeout(10_000) {
        while (true) {
            val event = events.receive()
            if (event is T && match(event)) return@withTimeout event
        }
        error("не дождались")
    }

    @Test
    fun `наблюдатель видит весь эфир и не может его уронить`() = runBlocking {
        val controller = StreamController(
            settingsRepository = SettingsRepository(store),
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
            engineFactory = { engine },
            observer = observer,
        )
        controller.start()

        assertEquals("start", events.receive())
        assertEquals(StreamPhase.Connecting, next<StreamPhase>())
        assertIs<StreamPhase.Live>(next<StreamPhase>())
        assertEquals(Triple(0, 1500, "start"), next<Triple<*, *, *>>())
        val second = next<StreamSecond> { it.stats != null }
        assertEquals(90, next<StreamSecond> { it.bitrateKbps > 0 }.rttMaxMs)
        val stats = assertNotNull(second.stats)
        assertEquals(1000, stats.sendRateKbps)
        assertEquals(0, stats.sndBufferMs)

        controller.setMaxBitrate(1000)
        assertEquals(StreamLimits(1000, 800, 1000, true), next<StreamLimits>())
        val limited = next<Triple<Int, Int, String>>()
        assertTrue(limited.second <= 1000, "$limited")

        // до обрыва: после него контроллер через 2 с подключится снова, и медленная машина это застаёт
        assertEquals(1, started)
        disconnected.complete(Unit)
        assertEquals(StreamPhase.Retrying(1, "сеть пропала"), next<StreamPhase.Retrying>().copy(unseenMs = 0))
        val empty = next<StreamSecond> { it.stats == null }
        assertEquals(0, empty.bitrateKbps)

        controller.stop()
        assertEquals("end", next<String>())
        controller.close()
    }
}
