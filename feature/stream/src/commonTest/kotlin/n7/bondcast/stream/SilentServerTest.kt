package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.SrtlaClient
import n7.bondcast.bonding.SrtlaEntrance
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.memes.AirState
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.thermal.ThermalMitigations
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Сервер закрыл соединение, а телефон об этом не узнал: сокет открыт, обрыва библиотека не видит. Время виртуальное. */
class SilentServerTest {

    private class Stand(private val test: TestScope, private val relayMoves: Boolean = true) {
        /** Отвечает ли сервер соединению с таким номером; считаем с единицы. */
        var answers: (connection: Int) -> Boolean = { true }
        var hasStats = true
        var acksCounted = true
        val targets = mutableListOf<StreamSettings>()
        private var connectedAt = 0L
        private var acks = 0
        private var rtt = RTT
        private val now get() = test.testScheduler.currentTime

        private val engine = object : StreamEngine {
            override val lastError: Throwable? = null
            override suspend fun prepare(settings: StreamSettings) = Unit
            override suspend fun startStream(settings: StreamSettings) {
                targets += settings
                connectedAt = now
                acks = 0
            }
            override suspend fun awaitDisconnect() = awaitCancellation()
            override suspend fun readStats(): StreamStats? {
                if (!hasStats) return null
                val answering = answers(targets.size)
                if (answering) acks++
                val age = now - connectedAt
                return StreamStats(
                    sendRateKbps = 1_000,
                    rttMs = if (answering) RTT else rtt,
                    pktLossTotal = 0,
                    pktRetransTotal = 0,
                    pktDropTotal = if (answering) 0 else (age / 10).toInt(),
                    sndBufferMs = if (answering) 45 else age.coerceIn(1, 1_510).toInt(),
                    bandwidthKbps = 5_000,
                    confirmedBytesTotal = if (answering) age * 125 else 0,
                    encoderLagMs = 0,
                    acksTotal = acks.takeIf { acksCounted },
                )
            }
            override suspend fun setVideoBitrate(kbps: Int) = Unit
            override fun availableCameras(): List<CameraOption> = emptyList()
            override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
            override suspend fun stopStream() = Unit
            override suspend fun release() = Unit
        }

        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }

        val controller = StreamController(
            settingsRepository = SettingsRepository(store),
            srtlaClient = object : SrtlaClient {
                private var moved = 0
                override val links = MutableStateFlow(emptyList<LinkInfo>())
                override val traffic = SessionTraffic()
                override suspend fun start(target: SrtlaTarget): Int = 4_000
                override suspend fun newEntrance(): SrtlaEntrance? =
                    if (relayMoves) SrtlaEntrance("127.10.1.${++moved}", 5_000 + moved) else null
                override suspend fun stop() = Unit
            },
            mitigations = ThermalMitigations(),
            foreground = object : StreamForeground {
                override fun start() = Unit
                override fun stop() = Unit
            },
            engineFactory = { engine },
            dispatcher = StandardTestDispatcher(test.testScheduler),
            timeSource = test.testTimeSource,
        )

        fun pass(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }
    }

    private fun stand(relayMoves: Boolean = true, block: suspend Stand.() -> Unit) = runTest {
        val stand = Stand(this, relayMoves)
        SettingsRepository(stand.store).save(StreamSettings(bondingEnabled = true, srtlaHost = "stream.example.org"))
        try {
            stand.block()
        } finally {
            // иначе при упавшей проверке runTest вечно крутит виртуальное время опроса
            stand.controller.stop()
            runCurrent()
        }
        assertEquals(StreamPhase.Idle, stand.controller.phase.value)
    }

    @Test
    fun `сервер замолчал и эфир подключается заново`() = stand {
        controller.start()
        pass(60_000)
        assertEquals(1, targets.size)
        answers = { it > 1 }
        pass(9_500)
        assertIs<StreamPhase.Live>(controller.phase.value)
        pass(1_000)
        val retrying = assertIs<StreamPhase.Retrying>(controller.phase.value)
        // столько зритель на самом деле уже ничего не видел
        assertTrue(retrying.unseenMs in 9_500..10_500, "${retrying.unseenMs}")
        assertEquals(Air(AirState.WAITING, retrying.unseenMs), controller.memesAir().first())
        assertTrue("acknowledgements" in assertNotNull(retrying.cause), retrying.cause)
        pass(1_000)
        assertIs<StreamPhase.Live>(controller.phase.value)
        assertEquals(2, targets.size)
        pass(600_000)
        assertEquals(2, targets.size)
    }

    @Test
    fun `сервер молчит с первой секунды`() = stand {
        answers = { it == 3 }
        controller.start()
        // по десять секунд на каждое глухое соединение и секунда паузы
        pass(25_000)
        assertEquals(3, targets.size)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `счётчика подтверждений нет и обрыв всё равно виден`() = stand {
        acksCounted = false
        controller.start()
        pass(60_000)
        assertEquals(1, targets.size)
        answers = { it > 1 }
        pass(13_000)
        assertEquals(2, targets.size)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `статистики нет как у RTMP и эфир не рвётся`() = stand {
        hasStats = false
        controller.start()
        pass(600_000)
        assertEquals(1, targets.size)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `каждая попытка идёт на новый локальный адрес`() = stand {
        answers = { it == 4 }
        controller.start()
        pass(60_000)
        assertEquals(
            listOf("127.10.1.1" to 5_001, "127.10.1.2" to 5_002, "127.10.1.3" to 5_003, "127.10.1.4" to 5_004),
            targets.map { it.host to it.port },
        )
    }

    @Test
    fun `релей не умеет менять адрес и вход прежний`() = stand(relayMoves = false) {
        controller.start()
        pass(1_000)
        assertEquals(listOf("127.0.0.1" to 4_000), targets.map { it.host to it.port })
    }

    private companion object {
        const val RTT = 60
    }
}
