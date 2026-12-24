package n7.bondcast.stream

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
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
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.thermal.ThermalMitigations
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Настоящий контроллер против придуманного сервера; время виртуальное, отсчёт в мс. */
class ReconnectTest {

    private enum class Server { UP, REJECTS, SILENT, CLOSES_AT_ONCE, CLOSES_IN_A_SECOND }

    private class Stand(private val test: TestScope) {
        var server = Server.UP
        val attempts = mutableListOf<Long>()
        val links = MutableStateFlow(emptyList<LinkInfo>())
        val network = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

        /** Замеры соединения, которому столько мс; null — их нет, как у RTMP. */
        var stats: (ageMs: Long) -> StreamStats? = { null }

        /** Сколько длится безнадёжная попытка. 3 с — обычное SRT, 12 с — через бондинг, см. BONDING_HANDSHAKE_MS. */
        var handshakeMs = 3_000L
        var handshakeRepeats = false
        private val connected = MutableStateFlow(false)
        private var connectedAt = 0L
        private val now get() = test.testScheduler.currentTime

        private val engine = object : StreamEngine {
            override val lastError: Throwable? = null
            override suspend fun prepare(settings: StreamSettings) = Unit
            override suspend fun startStream(settings: StreamSettings) {
                attempts += now
                when (server) {
                    Server.REJECTS -> error("отказ")
                    Server.SILENT -> {
                        // libsrt повторяет рукопожатие каждые 250 мс: ожившую сеть подхватит и начатая попытка
                        val until = now + handshakeMs
                        while (now < until && !(handshakeRepeats && server == Server.UP)) delay(250)
                        if (server != Server.UP || !handshakeRepeats) error("не отвечает")
                        connected.value = true
                    }
                    Server.UP, Server.CLOSES_AT_ONCE, Server.CLOSES_IN_A_SECOND -> connected.value = true
                }
                connectedAt = now
            }
            override suspend fun awaitDisconnect() {
                when (server) {
                    Server.CLOSES_AT_ONCE -> delay(50)
                    Server.CLOSES_IN_A_SECOND -> delay(1_000)
                    else -> connected.first { !it }
                }
            }
            override suspend fun readStats(): StreamStats? = stats(now - connectedAt)
            override suspend fun setVideoBitrate(kbps: Int) = Unit
            override fun availableCameras(): List<CameraOption> = emptyList()
            override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
            override suspend fun stopStream() = Unit
            override suspend fun release() = Unit
        }

        val controller = StreamController(
            settingsRepository = SettingsRepository(
                object : DataStore<Preferences> {
                    override val data = MutableStateFlow(emptyPreferences())
                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        transform(data.value).also { data.value = it }
                },
            ),
            srtlaClient = object : SrtlaClient {
                override val links get() = this@Stand.links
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
            networkArrivals = network,
            dispatcher = StandardTestDispatcher(test.testScheduler),
            timeSource = test.testTimeSource,
        )

        /** Минута эфира, потом обрыв; дальше сервер ведёт себя как [then]. */
        fun breakAfterMinute(then: Server) {
            controller.start()
            pass(60_000)
            assertIs<StreamPhase.Live>(controller.phase.value)
            attempts.clear()
            server = then
            drop()
        }

        fun drop() {
            connected.value = false
            test.runCurrent()
        }

        fun pass(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun gaps(): List<Long> = attempts.zipWithNext { a, b -> b - a }
    }

    private fun stand(block: Stand.() -> Unit) = runTest {
        val stand = Stand(this)
        try {
            stand.block()
        } finally {
            // иначе упавшая проверка не падает, а виснет: эфир крутится в виртуальном времени без конца
            stand.controller.stop()
            runCurrent()
        }
        assertEquals(StreamPhase.Idle, stand.controller.phase.value)
    }

    @Test
    fun `сервер ещё держит старый эфир и паузу это не удлиняет`() = stand {
        breakAfterMinute(then = Server.REJECTS)
        pass(5_000)
        assertEquals(List(attempts.size - 1) { 1_000L }, gaps())
        server = Server.UP
        pass(1_000)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `замеров нет - сколько зритель не видел неизвестно`() = stand {
        breakAfterMinute(then = Server.REJECTS)
        assertEquals(0, assertIs<StreamPhase.Retrying>(controller.phase.value).unseenMs)
    }

    @Test
    fun `обрыв не обнуляет время эфира`() = stand {
        assertNull(controller.airSinceEpochMs.value)
        controller.start()
        pass(60_000)
        val since = assertNotNull(controller.airSinceEpochMs.value)
        repeat(3) {
            server = Server.REJECTS
            drop()
            pass(2_000)
            assertEquals(since, controller.airSinceEpochMs.value)
            server = Server.UP
            pass(10_000)
            assertIs<StreamPhase.Live>(controller.phase.value)
            assertEquals(since, controller.airSinceEpochMs.value)
        }
        controller.stop()
        pass(100)
        assertNull(controller.airSinceEpochMs.value)
    }

    @Test
    fun `пауза не растёт выше пяти секунд`() = stand {
        breakAfterMinute(then = Server.REJECTS)
        pass(120_000)
        assertEquals(5_000L, gaps().max())
        server = Server.UP
        pass(5_000)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `появилась сеть и ждать незачем`() = stand {
        breakAfterMinute(then = Server.SILENT)
        pass(60_000)
        // середина паузы: попытка длится 3 с, пауза 5 с
        val last = attempts.last()
        while (attempts.last() == last) pass(100)
        pass(4_000)
        val before = attempts.size
        server = Server.UP
        network.tryEmit(Unit)
        pass(1)
        assertEquals(before + 1, attempts.size)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `сеть поднялась посреди безнадёжной попытки`() = stand {
        breakAfterMinute(then = Server.SILENT)
        pass(60_000)
        val last = attempts.last()
        while (attempts.last() == last) pass(100)
        pass(1_000)
        server = Server.UP
        network.tryEmit(Unit)
        pass(2_600)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `заработал линк бондинга и ждать незачем`() = stand {
        breakAfterMinute(then = Server.REJECTS)
        links.value = listOf(link(1, alive = false))
        pass(60_000)
        val last = attempts.last()
        while (attempts.last() == last) pass(100)
        pass(600)
        server = Server.UP
        links.value = listOf(link(1, alive = false).copy(queueMs = 7))
        pass(1)
        assertIs<StreamPhase.Retrying>(controller.phase.value)
        links.value = listOf(link(1, alive = true))
        pass(1)
        assertIs<StreamPhase.Live>(controller.phase.value)
    }

    @Test
    fun `неверный пароль не даёт шторма попыток`() = stand {
        server = Server.REJECTS
        controller.start()
        pass(600_000)
        assertTrue(attempts.size in 100..125, "${attempts.size}")
        assertEquals(listOf(2_000L, 4_000L, 5_000L, 5_000L), gaps().take(4))
    }

    @Test
    fun `отказ после рукопожатия не даёт шторма и после настоящего эфира`() = stand {
        breakAfterMinute(then = Server.CLOSES_AT_ONCE)
        pass(600_000)
        assertTrue(attempts.size in 100..135, "${attempts.size}")
        assertTrue(gaps().drop(10).all { it >= 5_000 }, "${gaps()}")
    }

    @Test
    fun `эфир рвётся каждые восемь секунд и пауза не растёт`() = stand {
        stats = { age -> stats(confirmedBytes = age * KBPS_1000) }
        controller.start()
        repeat(12) {
            pass(1_000)
            assertIs<StreamPhase.Live>(controller.phase.value, "эфир $it")
            pass(7_000)
            drop()
        }
        // восемь секунд эфира и секунда паузы
        assertTrue(gaps().all { it in 8_000..9_000 }, "${gaps()}")
    }

    @Test
    fun `отказ через секунду не даёт шторма хотя сервер успел принять данные`() = stand {
        stats = { age -> stats(confirmedBytes = age * KBPS_1000) }
        breakAfterMinute(then = Server.CLOSES_IN_A_SECOND)
        pass(600_000)
        assertTrue(gaps().drop(10).all { it >= 6_000 }, "${gaps()}")
    }

    @Test
    fun `выброшенное по опозданию не считается доставленным`() = stand {
        server = Server.UP
        // сервер молчит с самого начала: подтверждено ноль, и растёт только выброшенное
        stats = { age -> stats(confirmedBytes = 0, dropped = (age * KBPS_1000 / 1_360).toInt() + 1) }
        controller.start()
        repeat(6) {
            while (controller.phase.value !is StreamPhase.Live) pass(100)
            pass(5_000)
            drop()
        }
        assertTrue(gaps().last() >= 10_000, "${gaps()}")
    }

    @Test
    fun `обрыв не отменяет уже доставленного`() = stand {
        // три секунды эфира, потом сеть умерла, и счёт подтверждённого пошёл назад
        stats = { age -> stats(confirmedBytes = (minOf(age, 3_000) - (age - 3_000).coerceIn(0, 3_000)) * KBPS_1000) }
        controller.start()
        repeat(6) {
            while (controller.phase.value !is StreamPhase.Live) pass(100)
            pass(8_500)
            drop()
        }
        assertTrue(gaps().all { it <= 9_700 }, "${gaps()}")
    }

    @Test
    fun `мигающая сеть не разгоняет попытки`() = stand {
        breakAfterMinute(then = Server.REJECTS)
        repeat(600) {
            network.tryEmit(Unit)
            pass(100)
        }
        assertTrue(gaps().all { it >= 500 }, "${gaps()}")
    }

    private fun stats(confirmedBytes: Long, dropped: Int = 0) = StreamStats(
        sendRateKbps = 1_000,
        rttMs = 60,
        pktLossTotal = 0,
        pktRetransTotal = 0,
        pktDropTotal = dropped,
        sndBufferMs = 50,
        bandwidthKbps = 5_000,
        confirmedBytesTotal = confirmedBytes,
        encoderLagMs = 0,
    )

    /** Обрывы прогулки 19.12.2026: сколько мс после обрыва сотовая молчала и сколько тогда прошло до эфира. */
    @Test
    fun `на прогулке эфир вернулся бы вместе с сетью`() {
        for ((silentMs, wasMs) in listOf(59_100L to 72_300L, 17_900L to 20_200L, 23_500L to 73_000L)) stand {
            handshakeMs = 12_000
            handshakeRepeats = true
            breakAfterMinute(then = Server.SILENT)
            links.value = listOf(link(1, alive = false))
            pass(silentMs)
            server = Server.UP
            links.value = listOf(link(1, alive = true))
            pass(500)
            assertIs<StreamPhase.Live>(controller.phase.value, "молчала $silentMs мс, в тот раз ждали $wasMs")
        }
    }

    private fun link(id: Int, alive: Boolean) =
        LinkInfo(id, Transport.CELLULAR, RegState.ACTIVE, alive, sendRateKbps = 0, queueMs = 0, inFlight = 0, window = 0)

    private companion object {
        /** 1000 кбит/с в байтах за миллисекунду. */
        const val KBPS_1000 = 125L
    }
}
