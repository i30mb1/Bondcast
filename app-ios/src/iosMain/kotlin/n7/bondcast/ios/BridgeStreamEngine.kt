package n7.bondcast.ios

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import n7.bondcast.logging.Log
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.VideoCodec
import n7.bondcast.stream.AUDIO_KBPS
import n7.bondcast.stream.CameraOption
import n7.bondcast.stream.ConfirmedEstimate
import n7.bondcast.stream.StreamEngine
import n7.bondcast.stream.StreamStats
import n7.bondcast.stream.VideoSize
import n7.bondcast.stream.startBitrateKbps
import n7.srtla.abr.Sparing
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

/**
 * [StreamEngine] на iOS поверх [MediaBridge]. Повторяет поведение Android-движка там, где оно
 * видно контроллеру: prepare не бросает (иначе экран падал бы), а startStream сообщает, что
 * кодер не настроен.
 */
internal class BridgeStreamEngine(
    private val bridge: MediaBridge,
    private val initialCameraId: () -> String?,
    /** Мост открыл камеру — экрану пора перечитать её возможности. */
    private val onCameraOpened: () -> Unit = {},
    /** Открыть камеру на весь кадр; ответ — текст ошибки или null. Своя, когда вместе с ней открывают и вторую. */
    private val openCamera: suspend (id: String) -> String? = { id -> bridge.call { done -> bridge.selectCamera(id, done) } },
) : StreamEngine {

    private val confirmed = ConfirmedEstimate()

    override val voiceFirst: BridgeVoiceFirstTract? = (bridge as? BridgeVoiceFirst)?.let(::BridgeVoiceFirstTract)

    // HaishinMediaBridge умеет и то и другое; мост без этих протоколов (в тестах) — лестница и «голос вперёд» выключены
    override val liveResize: BridgeLiveResizeTract? =
        (bridge as? BridgeLiveResize)?.let { resize -> BridgeLiveResizeTract(resize, full = { appliedConfig?.let { VideoSize(it.width, it.height) } }) }

    @Volatile
    private var appliedConfig: BridgeVideoConfig? = null

    @Volatile
    private var disconnected = CompletableDeferred<String?>()

    /**
     * Идёт эфир: битрейтом владеет автобитрейт. Настройки в это время меняются (потолок, место
     * шагомера), и перенастройка кодера вернула бы битрейт к стартовому. На Android — так же.
     */
    @Volatile
    private var live = false

    @Volatile
    private var cameraOpened = false

    @Volatile
    override var lastError: Throwable? = null
        private set

    init {
        bridge.setOnDisconnected { reason ->
            live = false
            lastError = reason?.let(::IllegalStateException)
            disconnected.complete(reason)
        }
    }

    override suspend fun prepare(settings: StreamSettings) {
        openCameraOnce()
        if (live) return
        val config = settings.toVideoConfig()
        if (config == appliedConfig) return
        val error = bridge.call { done -> bridge.configure(config, done) }
        if (error == null) {
            appliedConfig = config
            liveResize?.onConfigured()
            // под новый кадр мост открывает пару камер заново, и умеет она уже другое
            if (cameraOpened) onCameraOpened()
        } else {
            Log.e(TAG, "кодер не настроен: $error")
        }
    }

    override suspend fun startStream(settings: StreamSettings) {
        // кадр меняли на прошлом соединении: новое начинается с полного, как на Android
        if (liveResize?.current != null && !live) appliedConfig = null
        prepare(settings)
        check(appliedConfig == settings.toVideoConfig()) { "video encoder is not configured" }
        disconnected = CompletableDeferred()
        confirmed.reset()
        val target = BridgeTarget(
            host = settings.host,
            port = settings.port,
            streamId = settings.streamId,
            passphrase = settings.passphrase,
            latencyMs = settings.latencyMs,
            rtmpUrl = if (settings.twitchDirectEnabled) settings.twitchRtmpUrl else "",
        )
        live = true
        val error = bridge.call { done -> bridge.connect(target, done) }
        if (error != null) {
            live = false
            val failure = IllegalStateException(error)
            lastError = failure
            throw failure
        }
    }

    override suspend fun awaitDisconnect() {
        disconnected.await()
    }

    override suspend fun readStats(): StreamStats? = bridge.stats()?.let {
        StreamStats(
            sendRateKbps = it.sendRateKbps,
            rttMs = it.rttMs,
            pktLossTotal = it.pktLossTotal,
            pktRetransTotal = it.pktRetransTotal,
            pktDropTotal = it.pktDropTotal,
            sndBufferMs = it.sndBufferMs,
            bandwidthKbps = it.bandwidthKbps,
            confirmedBytesTotal = confirmed.total(it.deliveredBytesTotal, it.pktDropTotal),
            // VideoToolbox не отдаёт отставание кодера наружу — на iOS показатель не считается
            encoderLagMs = 0,
            acksTotal = it.acksTotal,
            audioKbps = voiceFirst?.audioKbps,
            stillPicture = voiceFirst?.stillPicture == true,
            videoSize = liveResize?.current ?: appliedConfig?.let { c -> VideoSize(c.width, c.height) },
        )
    }

    override suspend fun setVideoBitrate(kbps: Int) {
        bridge.setBitrate(kbps)
    }

    override fun availableCameras(): List<CameraOption> =
        bridge.cameras().map { CameraOption(it.id, it.label, it.isFront) }

    override suspend fun switchCamera(cameraId: String): Result<Unit> {
        val error = openCamera(cameraId)
        if (error != null) return Result.failure(IllegalStateException(error))
        onCameraOpened()
        return Result.success(Unit)
    }

    override suspend fun stopStream() {
        voiceFirst?.apply(Sparing.None)
        suspendCancellableCoroutine { cont -> bridge.disconnect { if (cont.isActive) cont.resume(Unit) } }
        live = false
        // после остановки кодер настраивается заново, как на Android
        appliedConfig = null
    }

    override suspend fun release() {
        stopStream()
    }

    /** Камера открывается при первой подготовке — тогда разрешения уже выданы. */
    private suspend fun openCameraOnce() {
        if (cameraOpened) return
        val id = initialCameraId() ?: bridge.cameras().firstOrNull { !it.isFront }?.id ?: return
        val error = openCamera(id)
        if (error != null) {
            Log.e(TAG, "камера $id не открылась: $error")
            return
        }
        cameraOpened = true
        onCameraOpened()
    }

    private fun StreamSettings.toVideoConfig() = BridgeVideoConfig(
        width = width,
        height = height,
        fps = fps,
        bitrateKbps = startBitrateKbps,
        // Twitch RTMP не понимает HEVC — для прямого таргета H.264, как на Android
        hevc = videoCodec == VideoCodec.H265 && !twitchDirectEnabled,
        keyFrameIntervalSec = KEY_FRAME_INTERVAL_S,
        audioBitrateKbps = AUDIO_KBPS,
    )

    private companion object {
        const val TAG = "StreamCamera"

        // те же 2 с, что у Android-движка: I-кадр дорог, а SRT с ARQ переживает потерю
        const val KEY_FRAME_INTERVAL_S = 2
    }
}

/** Вызов моста с колбэком как suspend: ждёт ответа ровно один раз. */
private suspend fun MediaBridge.call(block: (done: (String?) -> Unit) -> Unit): String? =
    suspendCancellableCoroutine { cont ->
        block { error -> if (cont.isActive) cont.resume(error) }
    }
