package n7.bondcast.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.SrtlaClient
import n7.bondcast.bonding.SrtlaEntrance
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.logging.Log
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.forAir
import n7.bondcast.settings.hardLimitKbps
import n7.bondcast.settings.resolutionByApp
import n7.bondcast.thermal.ThermalMitigations
import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrController
import n7.srtla.abr.AbrSample
import n7.srtla.abr.LinkLoad
import n7.srtla.abr.LinksSignal
import n7.srtla.abr.QUALITY_EXTRA_MAX
import n7.srtla.abr.Sparing
import n7.srtla.abr.abrController
import n7.srtla.abr.resolutionLadder
import n7.srtla.time.monotonicNanos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.TimeSource

public sealed interface StreamPhase {
    data object Idle : StreamPhase
    data object Connecting : StreamPhase
    /** @param sinceEpochMs начало этого соединения, а не эфира: у каждого переподключения своё. */
    data class Live(val sinceEpochMs: Long) : StreamPhase

    /** @param unseenMs сколько до этой минуты сервер уже ничего не получал: обрыв видно не сразу. */
    data class Retrying(val attempt: Int, val cause: String?, val unseenMs: Long = 0) : StreamPhase
}

/**
 * Оркестратор стрим-сессии: держит фазу, крутит реконнект с backoff,
 * поднимает и опускает foreground-сервис.
 *
 * Общий для Android и iOS: пайплайн (камера → кодек → SRT) отдаёт платформа через [engineFactory],
 * а платформенная фабрика `StreamController(...)` собирает всё вместе.
 *
 * @param engineFactory пайплайн; параметр — какую камеру поднять первой (желаемая на момент старта).
 * @param usbCameraConnected подключена ли USB-камера (на iOS — всегда false).
 * @param observer кому рассказывать об эфире.
 * @param networkArrivals событие, когда появилась сеть: после обрыва подключаемся сразу, не досиживая паузу.
 * @param onClose освободить платформенные ресурсы после остановки (монитор USB и т.п.).
 */
public class StreamController(
    private val settingsRepository: SettingsRepository,
    private val srtlaClient: SrtlaClient,
    private val mitigations: ThermalMitigations,
    private val foreground: StreamForeground,
    engineFactory: (initialCameraId: () -> String?) -> StreamEngine,
    private val usbCameraConnected: StateFlow<Boolean> = MutableStateFlow(false),
    observer: StreamObserver = StreamObserver.None,
    private val networkArrivals: Flow<Unit> = emptyFlow(),
    private val onClose: () -> Unit = {},
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val nowNanos: () -> Long = ::monotonicNanos,
) {
    private val observer: StreamObserver = StreamObserverGuarded(observer)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val watched = StreamEngineWithAckWatchdog(engineFactory { _desiredCamera.value?.id }, timeSource)
    val engine: StreamEngine get() = watched

    private val _phase = MutableStateFlow<StreamPhase>(StreamPhase.Idle)
    val phase: StateFlow<StreamPhase> = _phase.asStateFlow()

    private val _airSinceEpochMs = MutableStateFlow<Long?>(null)

    /** Когда эфир вышел первый раз; null — ещё не выходил или закончен. Обрывы и переподключения счёт не сбрасывают. */
    val airSinceEpochMs: StateFlow<Long?> = _airSinceEpochMs.asStateFlow()

    private val _stats = MutableStateFlow<StreamStats?>(null)
    val stats: StateFlow<StreamStats?> = _stats.asStateFlow()

    private val _health = MutableStateFlow<StreamHealth?>(null)
    val health: StateFlow<StreamHealth?> = _health.asStateFlow()

    private val _videoBitrateKbps = MutableStateFlow(0)
    val videoBitrateKbps: StateFlow<Int> = _videoBitrateKbps.asStateFlow()

    private val _latencyMs = MutableStateFlow(StreamSettings().latencyMs)
    val latencyMs: StateFlow<Int> = _latencyMs.asStateFlow()

    private val _maxBitrateKbps = MutableStateFlow(StreamSettings().videoBitrateKbps)
    val maxBitrateKbps: StateFlow<Int> = _maxBitrateKbps.asStateFlow()

    private val _abrEnabled = MutableStateFlow(StreamSettings().abrEnabled)
    val abrEnabled: StateFlow<Boolean> = _abrEnabled.asStateFlow()

    private val _minBitrateKbps = MutableStateFlow(StreamSettings().minVideoBitrateKbps)
    val minBitrateKbps: StateFlow<Int> = _minBitrateKbps.asStateFlow()

    /** Твёрдый предел битрейта, заданный человеком; null — потолок выбрала автоматика. */
    private val hardLimitKbps = MutableStateFlow<Int?>(null)

    /** Сколько пределов, нажатых в окне «Связь», ещё пишется в настройки. */
    private val ownSaves = MutableStateFlow(0)

    private val baseCameras = engine.availableCameras().filterNot { it.id == USB_CAMERA_ID }
    private val usbOption = CameraOption(USB_CAMERA_ID, "USB", false)

    val cameras: StateFlow<List<CameraOption>> = usbCameraConnected
        .map { connected -> if (connected) baseCameras + usbOption else baseCameras }
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            if (usbCameraConnected.value) baseCameras + usbOption else baseCameras,
        )

    private val defaultCamera = baseCameras.firstOrNull { !it.isFront } ?: baseCameras.firstOrNull()

    // desired — намерение пользователя (последний тап побеждает), current — фактически применённая
    private val _desiredCamera = MutableStateFlow(defaultCamera)
    private val _currentCamera = MutableStateFlow(defaultCamera)
    val currentCamera: StateFlow<CameraOption?> = _currentCamera.asStateFlow()

    init {
        // единственная корутина применения: collectLatest отменяет устаревший свитч, финальным
        // всегда остаётся последний desired — гонки параллельных scope.launch на каждый тап больше нет
        scope.launch {
            _desiredCamera.collectLatest { option ->
                option ?: return@collectLatest
                // на старте desired==current (стартовый источник ставит prepare) — лишний свитч не нужен;
                // так же гасим повторный тап той же камеры
                if (option == _currentCamera.value) return@collectLatest
                engine.switchCamera(option.id)
                    .onSuccess { _currentCamera.value = option }
                    .onFailure { Log.w(TAG, "переключение камеры не удалось: $it") }
            }
        }
        scope.launch {
            usbCameraConnected.collect { connected ->
                if (!connected && _desiredCamera.value?.id == USB_CAMERA_ID) {
                    defaultCamera?.let { _desiredCamera.value = it }
                }
            }
        }
        scope.launch {
            // пределы поменяли в настройках или включили «Эксперта», у которого они свои, — окно «Связь» показывает новые сразу:
            // иначе первое же нажатие «+» записало бы поверх них прежнее число
            settingsRepository.settings.distinctUntilChangedBy { it.forAir().limits to it.hardLimitKbps }.collect {
                // свои нажатия приходят сюда же с опозданием и отменили бы следующее
                if (!isSessionActive && ownSaves.value == 0) showLimits(settingsRepository.settings.first())
            }
        }
    }

    /** Живые линки бондинга (пусто, когда бондинг выключен или не запущен). */
    val links: StateFlow<List<LinkInfo>> get() = srtlaClient.links

    /** Сколько унесла каждая сеть за этот эфир, а после него — за прошедший. */
    val traffic: SessionTraffic get() = srtlaClient.traffic

    private var sessionJob: Job? = null

    val isSessionActive: Boolean get() = sessionJob?.isActive == true

    fun start() {
        if (isSessionActive) return
        sessionJob = scope.launch { runSession() }
    }

    fun stop() {
        sessionJob?.cancel()
        sessionJob = null
    }

    fun close() {
        val job = sessionJob
        stop()
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { job?.join() }
            runCatching { engine.release() }
            runCatching { onClose() }
            scope.cancel()
        }
    }

    fun selectCamera(option: CameraOption) {
        _desiredCamera.value = option
    }

    fun setLatency(ms: Int) {
        val clamped = ms.coerceIn(LATENCY_MIN_MS, LATENCY_MAX_MS)
        if (clamped == _latencyMs.value) return
        saveLimit { copy(latencyMs = clamped) }
        _latencyMs.value = clamped
    }

    fun setMaxBitrate(kbps: Int) {
        val clamped = kbps.coerceIn(MAX_BITRATE_MIN_KBPS, MAX_BITRATE_MAX_KBPS)
        if (clamped == _maxBitrateKbps.value) return
        saveLimit { copy(videoBitrateKbps = clamped, bitrateChosen = true) }
        hardLimitKbps.value = clamped
        _maxBitrateKbps.value = clamped
    }

    fun setAbrEnabled(enabled: Boolean) {
        if (enabled == _abrEnabled.value) return
        saveLimit { copy(abrEnabled = enabled) }
        _abrEnabled.value = enabled
    }

    fun setMinBitrate(kbps: Int) {
        val clamped = kbps.coerceIn(MIN_BITRATE_FLOOR_KBPS, _maxBitrateKbps.value)
        if (clamped == _minBitrateKbps.value) return
        saveLimit { copy(minVideoBitrateKbps = clamped) }
        _minBitrateKbps.value = clamped
    }

    private fun saveLimit(change: StreamSettings.() -> StreamSettings) {
        ownSaves.update { it + 1 }
        scope.launch {
            runCatching {
                val saved = settingsRepository.settings.first().change()
                settingsRepository.save(saved)
                // без автобитрейта потолок автоматики стал бы самим битрейтом, и слабую сеть он бы залил
                if (hardLimitKbps.value == null) _maxBitrateKbps.value = saved.forAir().videoBitrateKbps
            }
            ownSaves.update { it - 1 }
        }
    }

    private fun showLimits(saved: StreamSettings) {
        val settings = saved.forAir()
        hardLimitKbps.value = saved.hardLimitKbps
        _latencyMs.value = settings.latencyMs
        _maxBitrateKbps.value = settings.videoBitrateKbps
        _abrEnabled.value = settings.abrEnabled
        _minBitrateKbps.value = settings.minVideoBitrateKbps
    }

    private suspend fun runSession() = coroutineScope {
        val saved = settingsRepository.settings.first()
        val settings = saved.forAir()
        showLimits(saved)
        srtlaClient.traffic.reset()
        foreground.start()
        observer.onSessionStart(settings)
        val arrivals = MutableStateFlow(0)
        launch {
            merge(
                networkArrivals.catch { Log.w(TAG, "за сетью не следим: $it") },
                srtlaClient.links.linkArrivals(),
            ).collect {
                Log.i(TAG, "появилась сеть или линк")
                arrivals.update { it + 1 }
            }
        }
        val pause = ReconnectPause(timeSource)
        val ladder = videoLadder(settings)
        val resizer = ladder?.let { launch { it.run() } }
        val sampler = launch { sampleStats(canAdapt = !settings.twitchDirectEnabled, ladder = ladder, onStats = pause::onStats) }
        // Twitch напрямую — одно RTMP-соединение, бондинг (SRTLA-релей) к нему не подключается
        val bonding = settings.bondingEnabled && !settings.twitchDirectEnabled
        Log.i(
            TAG,
            "сессия: " + when {
                settings.twitchDirectEnabled -> "twitch-direct ingest=${settings.twitchIngestUrl}"
                bonding -> "bonding srtla=${settings.srtlaHost}:${settings.srtlaPort}"
                else -> "srt=${settings.host}:${settings.port}"
            },
        )
        try {
            var localPort: Int? = null
            while (currentCoroutineContext().isActive) {
                setPhase(StreamPhase.Connecting)
                var failure: Throwable? = null
                val arrivalsBefore = arrivals.value
                try {
                    val latency = _latencyMs.value
                    val wanted = settings.copy(
                        latencyMs = latency,
                        videoBitrateKbps = _maxBitrateKbps.value,
                        minVideoBitrateKbps = _minBitrateKbps.value,
                        abrEnabled = _abrEnabled.value,
                    )
                    val effective = if (bonding) {
                        // relay стартует лениво и переживает SRT-реконнекты;
                        // если старт упал — попробуем снова на следующей итерации
                        val port = localPort
                            ?: srtlaClient.start(SrtlaTarget(settings.srtlaHost, settings.srtlaPort, settings.homeServer))
                                .also { localPort = it }
                        val entrance = srtlaClient.newEntrance() ?: SrtlaEntrance("127.0.0.1", port)
                        wanted.copy(
                            host = entrance.host,
                            port = entrance.port,
                        )
                    } else {
                        wanted
                    }
                    engine.startStream(effective)
                    pause.onLive()
                    val now = Clock.System.now().toEpochMilliseconds()
                    _airSinceEpochMs.update { it ?: now }
                    setPhase(StreamPhase.Live(now))
                    val latencyChanged = awaitDisconnectOrLatencyChange(latency)
                    pause.onLiveEnded()
                    if (latencyChanged) {
                        engine.stopStream()
                        continue
                    }
                    Log.w(TAG, "SRT-соединение оборвалось: ${engine.lastError?.message ?: "без ошибки"}")
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (e: Exception) {
                    failure = e // старт не удался — уходим в retry ниже
                    Log.w(TAG, "старт не удался: $e")
                }
                engine.stopStream()
                val wait = pause.next()
                setPhase(StreamPhase.Retrying(pause.attempt, failure?.message ?: engine.lastError?.message, watched.silence.inWholeMilliseconds))
                awaitRetry(wait, arrivals, arrivalsBefore)
            }
        } finally {
            withContext(NonCancellable) {
                sampler.cancelAndJoin()
                resizer?.cancelAndJoin()
                engine.stopStream()
                if (bonding) srtlaClient.stop()
                foreground.stop()
                // до Idle: с ним оживает кнопка, и новый эфир не должен попасть под конец старого
                observer.onSessionEnd()
                setPhase(StreamPhase.Idle)
                _airSinceEpochMs.value = null
                _stats.value = null
                _health.value = null
                _videoBitrateKbps.value = 0
            }
        }
    }

    private fun setPhase(phase: StreamPhase) {
        Log.i(TAG, "фаза → $phase")
        _phase.value = phase
        if (phase != StreamPhase.Idle) observer.onPhase(phase)
    }

    /**
     * Лестница разрешений: на слабой сети кадр меньше, сервер доводит его до 1080p. Только когда разрешение решает приложение и
     * эфир подстраивается под сеть: прямой Twitch не подстраивается, и улучшать там некому.
     */
    private fun videoLadder(settings: StreamSettings): VideoLadder? {
        if (!settings.resolutionByApp || settings.twitchDirectEnabled) return null
        val decide = resolutionLadder(settings.fps) { Log.i(TAG, it) }
        return VideoLadder(VideoSize(settings.width, settings.height), decide, observer) { engine.liveResize }
    }

    private fun buildAbr(enabled: Boolean, config: AbrConfig): AbrController? =
        if (enabled) abrController(config, voiceFirst = engine.voiceFirst != null) { Log.i(TAG, it) } else null

    private suspend fun awaitDisconnectOrLatencyChange(current: Int): Boolean = coroutineScope {
        val disconnect = async { engine.awaitDisconnect() }
        val latency = async { _latencyMs.first { it != current } }
        try {
            select {
                disconnect.onAwait { false }
                latency.onAwait { true }
            }
        } finally {
            disconnect.cancel()
            latency.cancel()
        }
    }

    /** @param canAdapt false — RTMP: статистики сети нет, подстраиваться не по чему, держим потолок. */
    private suspend fun sampleStats(canAdapt: Boolean, ladder: VideoLadder?, onStats: (StreamStats) -> Unit) {
        val monotonic = TimeSource.Monotonic.markNow()
        var curMax = _maxBitrateKbps.value
        var abrLatency = _latencyMs.value
        var abrOn = _abrEnabled.value
        var curMin = _minBitrateKbps.value
        var curLimit = hardLimitKbps.value
        var config = abrConfig(curMin, curMax, abrLatency)
        var abr = buildAbr(abrOn, config)
        val links = LinksSignal()
        val weakStart = WeakStart()
        var wasLive = false
        var desiredKbps = curMax
        var qualityExtra = 0.0
        var appliedKbps = 0
        var prevStats: StreamStats? = null
        var prevAtMs = 0L
        val sendRates = ArrayList<Int>(PUBLISH_EVERY)
        val second = SecondMeter()
        var ticks = 0
        var seenLinks = emptyList<LinkInfo>()
        while (currentCoroutineContext().isActive) {
            val linksNow = srtlaClient.links.value
            if (linksNow != seenLinks) {
                seenLinks = linksNow
                observer.onLinks(linksNow)
            }
            if (ticks++ == PUBLISH_EVERY) {
                ticks = 1
                observer.onSecond(second.take(appliedKbps, linksNow))
            }
            if (_latencyMs.value != abrLatency || _maxBitrateKbps.value != curMax ||
                _abrEnabled.value != abrOn || _minBitrateKbps.value != curMin || hardLimitKbps.value != curLimit
            ) {
                abrLatency = _latencyMs.value
                curMax = _maxBitrateKbps.value
                abrOn = _abrEnabled.value
                curMin = _minBitrateKbps.value
                curLimit = hardLimitKbps.value
                config = abrConfig(curMin, curMax, abrLatency)
                desiredKbps = desiredKbps.coerceIn(config.minKbps, config.maxKbps)
                // включили посреди эфира — начинаем с текущего битрейта, сдвинули пределы — сеть помним
                abr = if (!abrOn) null else abr?.also { it.updateConfig(config) } ?: buildAbr(true, config)?.also { it.reset(desiredKbps) }
                if (wasLive) engine.limitVideoBitrate(curLimit)
                observer.onLimits(StreamLimits(curMax, curMin, abrLatency, abrOn))
            }
            val live = _phase.value is StreamPhase.Live
            if (live) {
                if (!wasLive) {
                    wasLive = true
                    engine.readStats()
                    desiredKbps = if (abr != null && canAdapt) weakStart.startKbps(nowNanos(), linksNow.ids(), config) else curMax
                    abr?.reset(desiredKbps)
                    links.update(srtlaClient.links.value.map(LinkInfo::load))
                    engine.limitVideoBitrate(curLimit)
                    qualityExtra = if (abr != null && canAdapt) 0.0 else QUALITY_EXTRA_MAX
                    engine.setQualityExtra(qualityExtra)
                    engine.setVideoBitrate(desiredKbps)
                    ladder?.onConnected()
                    _videoBitrateKbps.value = desiredKbps
                    observer.onBitrate(0, desiredKbps, "start")
                    appliedKbps = desiredKbps
                    prevStats = null
                    sendRates.clear()
                    delay(STATS_INTERVAL_MS)
                    continue
                }
                val stats = engine.readStats()
                if (stats == null) {
                    _stats.value = null
                    _health.value = null
                }
                if (stats != null) {
                    onStats(stats)
                    links.update(srtlaClient.links.value.map(LinkInfo::load))
                    second.add(stats, links.queueMs)
                    weakStart.onSample(nowNanos(), stats.confirmedBytesTotal, links.queueMs, linksNow.ids())
                }
                var reason = "limits"
                if (abr != null && canAdapt) {
                    if (stats != null) {
                        val decision = abr.onSample(
                            AbrSample(
                                nowNanos = nowNanos(),
                                rttMs = stats.rttMs,
                                sndBufferMs = stats.sndBufferMs,
                                deliveredBytesTotal = stats.confirmedBytesTotal,
                                pktLossTotal = stats.pktLossTotal,
                                pktDropTotal = stats.pktDropTotal,
                                linkQueueMs = links.queueMs,
                                lostShare = links.lostShare,
                                freeLink = links.freeLink,
                                thinAudio = (stats.audioKbps ?: AUDIO_KBPS) < AUDIO_KBPS,
                            ),
                        )
                        engine.voiceFirst?.apply(decision.sparing)
                        qualityExtra = decision.qualityExtra
                        desiredKbps = decision.targetKbps
                        if (decision.changed) reason = decision.reason
                    }
                } else {
                    desiredKbps = curMax
                    qualityExtra = QUALITY_EXTRA_MAX
                    engine.voiceFirst?.apply(Sparing.None)
                }
                val cap = mitigations.bitrateCapFraction.value?.let { (curMax * it).roundToInt() }
                val effective = cap?.let { min(desiredKbps, it) } ?: desiredKbps
                // Раньше самого битрейта: иначе на снижении кодер успел бы получить новый битрейт с прежней надбавкой. Битрейт урезали
                // из-за нагрева — сверх разрешённого не просим
                engine.setQualityExtra(if (effective < desiredKbps) 0.0 else qualityExtra)
                if (effective != appliedKbps) {
                    engine.setVideoBitrate(effective)
                    observer.onBitrate(appliedKbps, effective, if (effective < desiredKbps) "heat" else reason)
                    _videoBitrateKbps.value = effective
                    appliedKbps = effective
                }
                ladder?.onSample(nowNanos(), effective, links.queueMs, adapts = abr != null && canAdapt)
                // автобитрейту нужны частые замеры, а на экране числа меняются раз в секунду
                if (stats != null) sendRates.add(stats.sendRateKbps)
                if (stats != null && sendRates.size >= PUBLISH_EVERY) {
                    val shown = stats.copy(sendRateKbps = sendRates.average().roundToInt())
                    sendRates.clear()
                    _stats.value = shown
                    val now = monotonic.elapsedNow().inWholeMilliseconds
                    val target = if (_videoBitrateKbps.value > 0) _videoBitrateKbps.value else curMax
                    _health.value = streamHealth(
                        prev = prevStats,
                        cur = shown,
                        elapsedMs = now - prevAtMs,
                        targetKbps = target,
                        latencyMs = abrLatency,
                    )
                    prevStats = shown
                    prevAtMs = now
                }
            } else {
                _stats.value = null
                _health.value = null
                prevStats = null
                appliedKbps = 0
            }
            wasLive = live
            delay(STATS_INTERVAL_MS)
        }
    }

    private companion object {
        const val TAG = "StreamSession"
        const val STATS_INTERVAL_MS = 200L
        const val PUBLISH_EVERY = 5
        const val LATENCY_MIN_MS = 250
        const val LATENCY_MAX_MS = 8_000
        const val MAX_BITRATE_MIN_KBPS = 500
        const val MAX_BITRATE_MAX_KBPS = 20_000
        const val MIN_BITRATE_FLOOR_KBPS = 300
    }
}

private val StreamSettings.limits get() = StreamLimits(videoBitrateKbps, minVideoBitrateKbps, latencyMs, abrEnabled)

private fun List<LinkInfo>.ids(): Set<Int> = mapTo(HashSet(), LinkInfo::id)

private fun LinkInfo.load() = LinkLoad(id, alive, sendRateKbps, queueMs, spare)
