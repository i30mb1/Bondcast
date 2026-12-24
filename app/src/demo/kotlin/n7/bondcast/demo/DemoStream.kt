package n7.bondcast.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.SrtlaClient
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.settings.StreamSettings
import n7.bondcast.stream.CameraOption
import n7.bondcast.stream.StreamEngine
import n7.bondcast.stream.StreamStats
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Линки с придуманными скоростями. Снимок — пять раз в секунду, скорость новая раз в секунду, как у настоящих. */
internal class DemoLinks(private val scene: DemoScene, private val scope: CoroutineScope) : SrtlaClient {

    private val _links = MutableStateFlow<List<LinkInfo>>(emptyList())
    override val links: StateFlow<List<LinkInfo>> = _links
    override val traffic = SessionTraffic()
    private var job: Job? = null

    override suspend fun start(target: SrtlaTarget): Int {
        job?.cancel()
        job = scope.launch {
            var tick = 0
            // эфир как будто идёт уже двенадцать минут; в эфир с нуля или со второй попытки — ничего не добавляем
            if (traffic.snapshot().isEmpty() && scene.name !in setOf("cafe", "never")) traffic.counter(Transport.WIFI).takeIf { scene.name != "cell" }?.add(386_000_000)
            traffic.counter(Transport.CELLULAR).takeIf { traffic.snapshot()[Transport.CELLULAR] == null && scene.name !in setOf("spare", "never", "wifi") }?.add(94_000_000)
            while (true) {
                _links.value = snapshot(tick++)
                for (link in _links.value) traffic.counter(link.transport).add(link.sendRateKbps * 1000 / 8 / 5)
                delay(200.milliseconds)
            }
        }
        return 1
    }

    override suspend fun stop() {
        job?.cancel()
        _links.value = emptyList()
    }

    private fun snapshot(tick: Int): List<LinkInfo> {
        val second = tick / 5
        val wave = (second * 7 % 10) * 30
        val wifi = link(1, Transport.WIFI, 3_950 + wave, tick)
        val cell = link(2, Transport.CELLULAR, 1_090 - wave / 2, tick)
        return when (scene.name) {
            "spare" -> listOf(link(1, Transport.WIFI, 5_040 + wave, tick), link(2, Transport.CELLULAR, 24, tick).copy(spare = true))
            "cafe" -> listOf(silent(1, Transport.WIFI), link(2, Transport.CELLULAR, 3_150 + wave, tick))
            "wifi" -> listOf(link(1, Transport.WIFI, 5_040 + wave, tick))
            "cell" -> listOf(link(2, Transport.CELLULAR, 4_100 + wave, tick))
            "joining" -> listOf(silent(1, Transport.WIFI).takeIf { second > 1 }, cell.copy(sendRateKbps = 4_000)).filterNotNull()
            "joined" -> if (second < 15) listOf(cell) else listOf(cell, wifi)
            "lost" -> if (second < 15) listOf(wifi, cell) else listOf(cell.copy(sendRateKbps = 3_300 + wave))
            "tunnel" -> if (second < 12) listOf(wifi, cell) else emptyList()
            "silent" -> if (second < 12) listOf(wifi, cell) else listOf(silent(1, Transport.WIFI), silent(2, Transport.CELLULAR))
            "never" -> listOf(silent(1, Transport.WIFI), silent(2, Transport.CELLULAR))
            "reconnect" -> if (second < 12) listOf(wifi, cell) else listOf(silent(1, Transport.WIFI), silent(2, Transport.CELLULAR))
            else -> listOf(wifi, cell)
        }
    }

    private fun link(id: Int, transport: Transport, kbps: Int, tick: Int) = LinkInfo(
        id = id,
        transport = transport,
        reg = RegState.ACTIVE,
        alive = true,
        sendRateKbps = kbps,
        queueMs = tick % 5,
        // меняется на каждом снимке, как и у настоящего линка
        inFlight = 20 + tick % 17,
        window = 20_000,
    )

    private fun silent(id: Int, transport: Transport) =
        LinkInfo(id, transport, RegState.WAIT_REG2, alive = false, sendRateKbps = 0, queueMs = 0, inFlight = 0, window = 0)
}

internal class DemoEngine(private val scene: DemoScene) : StreamEngine {

    private val startedAt = TimeSource.Monotonic.markNow()
    private var sessions = 0
    override val lastError: Throwable? = null

    override suspend fun prepare(settings: StreamSettings): Unit = Unit

    override suspend fun startStream(settings: StreamSettings) {
        if (scene.name == "never" || scene.name == "reconnect" && sessions++ > 0) {
            delay(3_000)
            error("сервер не отвечает")
        }
    }

    override suspend fun awaitDisconnect() {
        if (scene.name == "reconnect") delay(12_000) else awaitCancellation()
    }

    override suspend fun readStats(): StreamStats {
        val ms = startedAt.elapsedNow().inWholeMilliseconds
        // потеря-другая раз в семь секунд: без них не бывает ни одного настоящего эфира
        val losses = (ms / 7_000).toInt() * 3
        return StreamStats(
            sendRateKbps = 5_040,
            rttMs = 62,
            pktLossTotal = losses,
            pktRetransTotal = losses,
            pktDropTotal = 0,
            sndBufferMs = if (scene.name == "weak") 700 else 80,
            bandwidthKbps = 9_300,
            confirmedBytesTotal = ms * 620,
            encoderLagMs = 12,
        )
    }

    override suspend fun setVideoBitrate(kbps: Int): Unit = Unit
    override fun availableCameras(): List<CameraOption> =
        listOf(CameraOption("front", "Фронт", true), CameraOption("main", "Осн", false))
    override suspend fun switchCamera(cameraId: String): Result<Unit> = Result.success(Unit)
    override suspend fun stopStream(): Unit = Unit
    override suspend fun release(): Unit = Unit
}
