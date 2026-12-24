package n7.bondcast.stream

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.util.Log
import android.util.Size
import android.view.Surface
import io.github.thibaultbee.streampack.core.configuration.mediadescriptor.createDefaultTsServiceInfo
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.VideoCodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.CompositeEndpointFactory
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.ts.TsMuxer
import io.github.thibaultbee.streampack.core.elements.processing.video.DefaultSurfaceProcessorFactory
import io.github.thibaultbee.streampack.core.elements.sources.video.IVideoSourceInternal
import io.github.thibaultbee.streampack.core.elements.utils.extensions.isNaturalToPortrait
import io.github.thibaultbee.streampack.core.streamers.single.SingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.cameraSingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.setConfig
import io.github.thibaultbee.streampack.ext.rtmp.configuration.mediadescriptor.RtmpMediaDescriptor
import io.github.thibaultbee.streampack.ext.rtmp.elements.endpoints.RtmpEndpointFactory
import io.github.thibaultbee.streampack.ext.srt.configuration.mediadescriptor.SrtMediaDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import n7.bondcast.camerax.CameraXVideoSourceFactory
import n7.bondcast.feature.stream.R
import n7.bondcast.overlay.FrameShaders
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.VideoCodec
import n7.bondcast.uvc.UvcVideoSourceFactory
import n7.srtla.abr.InputRate
import n7.srtla.abr.SendPace
import n7.srtla.abr.Sparing
import kotlin.concurrent.Volatile
import kotlin.math.min
import kotlin.math.roundToInt

/** Интервал I-кадров, секунды. См. комментарий на месте использования. */
private const val GOP_DURATION_S = 2f

private const val AUDIO_BPS = AUDIO_KBPS * 1000L

/**
 * Сколько ждать рукопожатия через бондинг. Штатных 3 с не хватает, когда до сервера и обратно больше секунды:
 * сначала линк вступает в группу, потом ещё два круга самого рукопожатия — и такой эфир не начался бы никогда.
 * libsrt повторяет его каждые 250 мс, поэтому ожившая сеть подхватит и начатую попытку. Дольше нельзя: через
 * 15 с тишины сервер забывает группу, и рукопожатие, начатое в старой, в новой уже не закончить.
 */
private const val BONDING_HANDSHAKE_MS = 12_000

private const val STILL_KBPS = 150

internal class StreamPackEngine(
    private val context: Context,
    private val overlayCompositor: OverlayCompositor,
    private val shaders: FrameShaders,
    // стартовый источник поднимается по desired-камере контроллера, а не по «дефолтной тыловой»
    private val initialCameraId: () -> String? = { null },
) : StreamEngine {

    private var streamer: SingleStreamer? = null
    private var sink: SendTimeSrtSink? = null
    private var voice: StreamPackVoiceFirst? = null
    private val pace = SendPace()
    private val input = InputRate()
    private val frameRate = FrameRate()
    private val encoderRate = EncoderRate()

    /** Битрейт, который просил автобитрейт. */
    @Volatile
    private var wantedKbps = 0

    /** Предел, заданный человеком, см. [limitVideoBitrate]. */
    @Volatile
    private var limitKbps = Int.MAX_VALUE

    /** Надбавка на качество, см. [setQualityExtra]. */
    @Volatile
    private var qualityExtra = 0.0
    private var appliedSettings: StreamSettings? = null

    /** Настройка штатного кодера видео: свои кодеры другого размера берут её же, см. [LiveResize]. */
    @Volatile
    private var appliedVideo: VideoCodecConfig? = null
    private var hevcUnavailable = false

    // таргет вморожен в endpointFactory на момент создания streamer — смена свой-сервер↔Twitch требует пересоздания
    private var appliedTarget: Boolean? = null
    private val streamerLock = Mutex()

    // пайплайн собирается заново, а у прямого RTMP этого и вовсе нет: спрашиваем каждый раз
    override val voiceFirst: VoiceFirstTract = VoiceFirstTract { sparing ->
        voice?.let {
            // зовут пять раз в секунду, а кодер трогаем, только когда картинка замерла или ожила
            val was = it.picture.still
            it.apply(sparing)
            if (it.picture.still != was) applyBitrate()
        }
    }

    // только в эфире на свой сервер: прямой RTMP идёт мимо нашей упаковки
    override val liveResize: LiveResizeTract?
        get() = if (voice == null) null else resizeTract

    private val resizeTract = LiveResizeTract { height -> resizeLive(height)?.let { VideoSize(it.width, it.height) } }

    override val lastError: Throwable?
        get() = streamer?.throwableFlow?.value

    @SuppressLint("MissingPermission")
    override suspend fun prepare(settings: StreamSettings): Unit = streamerLock.withLock {
        if (streamer != null && appliedTarget != settings.twitchDirectEnabled) {
            releaseStreamer()
        }
        val current = streamer ?: createStreamer(settings)
        if (appliedSettings == settings) return@withLock
        if (current.isStreamingFlow.value) return@withLock
        // Twitch RTMP не понимает HEVC — форсим H.264 для прямого таргета; и если HEVC на этом
        // устройстве уже не создался, не пробуем его на каждом переподключении
        val wanted = if (settings.twitchDirectEnabled || hevcUnavailable) VideoCodec.H264.mime else settings.videoCodec.mime
        // Кодера может не оказаться (программный HEVC на эмуляторе не тянет 1080p, на слабых
        // телефонах его нет вовсе) — тогда prepare бросал и ронял приложение. Теперь откат на H.264,
        // а не создался и он — запись в журнал, без падения. Пайплайн при этом НЕ пересоздаём:
        // после release() у StreamPack продолжает работать сборщик конфигурации и роняет процесс.
        val applied = runCatching { configure(current, settings, wanted) }
            .recoverCatching { error ->
                // нажали «Завершить» посреди настройки: кодер тут ни при чём, а приговор ему — до перезапуска приложения
                currentCoroutineContext().ensureActive()
                if (wanted == VideoCodec.H264.mime) throw error
                Log.w("StreamCamera", "кодер $wanted недоступен, откат на H.264: $error")
                hevcUnavailable = true
                configure(current, settings, VideoCodec.H264.mime)
            }
        currentCoroutineContext().ensureActive()
        applied.onFailure { Log.e("StreamCamera", "кодер не настроен", it) }
        if (applied.isSuccess) appliedSettings = settings
    }

    @SuppressLint("MissingPermission")
    private suspend fun createStreamer(settings: StreamSettings): SingleStreamer {
        val newSink = if (settings.twitchDirectEnabled) null else SendTimeSrtSink(Dispatchers.IO)
        val newVoice = if (newSink == null) null else StreamPackVoiceFirst(TsMuxer().apply { addService(createDefaultTsServiceInfo()) })
        val factory = if (newSink == null || newVoice == null) {
            RtmpEndpointFactory()
        } else {
            // свой sink вместо штатного: без srcTime из MediaCodec PTS (см. SendTimeSrtSink)
            CompositeEndpointFactory(newVoice.muxer, newSink)
        }
        return cameraSingleStreamer(
            context,
            audioSourceFactory = MicrophoneOnTime.Factory(),
            endpointFactory = factory,
            defaultRotation = landscapeRotation(),
            surfaceProcessorFactory = newVoice?.picture ?: DefaultSurfaceProcessorFactory(),
        ).also {
            newVoice?.attach(it)
            streamer = it
            sink = newSink
            voice = newVoice
            appliedTarget = settings.twitchDirectEnabled
            val camId = initialCameraId() ?: defaultCameraId()
            val res = runCatching { it.setVideoSource(sourceFactory(camId)) }
            Log.i("StreamCamera", "init setVideoSource($camId) -> ${res.exceptionOrNull()?.toString() ?: "ok"}")
        }
    }

    private suspend fun configure(streamer: SingleStreamer, settings: StreamSettings, mime: String) {
        // прямой Twitch идёт мимо SRT и без автобитрейта: там кодеру слушаться некого
        encoderRate.choose(mime, wanted = !settings.twitchDirectEnabled)
        val video = VideoCodecConfig(
                mimeType = mime,
                // не с потолка: первый же ключевой кадр залил бы слабую сеть
                startBitrate = settings.startBitrateKbps * 1000,
                resolution = Size(settings.width, settings.height),
                fps = settings.fps,
                // I-кадр раз в 2 с вместо дефолтной 1 с: I весит в разы больше P, и при GOP=1s
                // ~3% кадров съедали заметную долю битрейта. Освободившиеся биты уходят в
                // детализацию — качество кадра растёт при той же сетевой нагрузке.
                // Расплата: артефакт после потери живёт дольше до следующего I. Для SRT с ARQ
                // приемлемо; Twitch RTMP — тоже (их рекомендация как раз 2 с).
                gopDurationInS = GOP_DURATION_S,
                customize = { fallback -> encoderRate.customize(this, fallback) },
            )
        streamer.setConfig(AudioCodecConfig(startBitrate = AUDIO_KBPS * 1000), video)
        appliedVideo = video
    }

    private suspend fun releaseStreamer() {
        runCatching { streamer?.release() }
        streamer = null
        sink = null
        voice = null
        appliedSettings = null
    }

    override suspend fun startStream(settings: StreamSettings) {
        prepare(settings)
        // prepare не бросает, когда кодер не создался, — сообщаем об этом здесь, контроллер покажет ошибку
        check(appliedSettings == settings) { "video encoder is not configured" }
        val current = requireNotNull(streamer)
        // open() блокирует до конца хендшейка (секунды при недоступном сервере) — держим его ВНЕ
        // streamerLock, иначе switchCamera/setVideoBitrate висят до таймаута коннекта
        if (settings.twitchDirectEnabled) {
            current.open(RtmpMediaDescriptor(Uri.parse(settings.twitchRtmpUrl)))
        } else {
            current.open(
                SrtMediaDescriptor(
                    host = settings.host,
                    port = settings.port,
                    streamId = settings.streamId,
                    passPhrase = settings.passphrase.ifBlank { null },
                    latency = settings.latencyMs,
                    connectionTimeout = if (settings.bondingEnabled) BONDING_HANDSHAKE_MS else null,
                ),
            )
        }
        // новый сокет начинает с темпа из конфига кодека
        streamerLock.withLock {
            pace.reset()
            input.reset()
            frameRate.reset()
            wantedKbps = settings.startBitrateKbps
            // после обрыва StreamPack останавливает эфир сам, мимо stopStream: свои кодеры прошлого соединения убрать здесь
            voice?.resize?.reset()
        }
        current.startStream()
    }

    override suspend fun awaitDisconnect() {
        val current = streamer ?: return
        current.isOpenFlow.first { isOpen -> !isOpen }
    }

    override suspend fun readStats(): StreamStats? = streamerLock.withLock {
        val current = streamer ?: return@withLock null
        if (!current.isOpenFlow.value) return@withLock null
        val stats = runCatching { sink?.metrics }.getOrNull() ?: return@withLock null
        val rttMs = stats.msRTT.roundToInt()
        val now = System.nanoTime()
        sink?.let { input.onTotal(it.writtenBytes, now) }
        voice?.let { frameRate.onTotal(it.videoFrames, now) }
        if (pace.onStats(stats.msSndBuf, rttMs, now, input.kbps)) applyPace()
        StreamStats(
            sendRateKbps = (stats.mbpsSendRate * 1000).roundToInt(),
            rttMs = rttMs,
            pktLossTotal = stats.pktSndLossTotal,
            pktRetransTotal = stats.pktRetransTotal,
            pktDropTotal = stats.pktSndDropTotal,
            sndBufferMs = stats.msSndBuf,
            bandwidthKbps = (stats.mbpsBandwidth * 1000).roundToInt(),
            confirmedBytesTotal = sink?.confirmedBytes(stats) ?: 0L,
            encoderLagMs = sink?.encoderLagMs ?: 0,
            acksTotal = stats.pktRecvACKTotal,
            audioKbps = voice?.audioKbps,
            stillPicture = voice?.picture?.still == true,
            inputKbps = input.kbps,
            videoFps = frameRate.fps,
            videoSize = voice?.resize?.liveSize?.let { VideoSize(it.width, it.height) },
        )
    }

    override suspend fun setVideoBitrate(kbps: Int) {
        val current = streamer ?: return
        streamerLock.withLock {
            if (!current.isStreamingFlow.value) return@withLock
            wantedKbps = kbps
            applyBitrate()
            if (pace.onBitrate(kbps, System.nanoTime())) applyPace()
        }
    }

    override suspend fun limitVideoBitrate(kbps: Int?) = streamerLock.withLock {
        val limit = kbps ?: Int.MAX_VALUE
        if (limit == limitKbps) return@withLock
        limitKbps = limit
        if (streamer?.isStreamingFlow?.value == true) applyBitrate()
    }

    override suspend fun setQualityExtra(share: Double) {
        // зовут пять раз в секунду, а меняется она редко
        if (share == qualityExtra) return
        streamerLock.withLock {
            qualityExtra = share
            if (streamer?.isStreamingFlow?.value == true) applyBitrate()
        }
    }

    /**
     * Пока картинка стоит, кодер получает один и тот же кадр и лишний битрейт тратит на его дорисовку: на A024 при заданных 300
     * кадр за шесть секунд вырастал со ста байт до килобайт. При 150 остаётся сотня, и сеть достаётся голосу.
     */
    private fun applyBitrate() {
        val kbps = if (voice?.picture?.still == true) min(STILL_KBPS, wantedKbps) else wantedKbps
        val bps = encoderRate.askKbps(kbps, qualityExtra, limitKbps) * 1000
        runCatching { streamer?.videoEncoder?.bitrate = bps }
        // свой кодер другого размера получает тот же битрейт: автобитрейт про смену кадра не знает
        voice?.resize?.setBitrate(bps)
    }

    /** Сменить высоту кадра посреди эфира, не трогая соединение и звук, см. [LiveResize]. @return кадр, который теперь в эфире. */
    private suspend fun resizeLive(height: Int): Size? {
        val (resize, config, main) = streamerLock.withLock {
            val current = streamer ?: return null
            if (!current.isStreamingFlow.value) return null
            Triple(voice?.resize ?: return null, appliedVideo ?: return null, current.videoEncoder ?: return null)
        }
        return resize.resize(height, config, main, encoderRate.isObedient)
    }

    private fun applyPace() {
        runCatching { sink?.setInputBandwidth(pace.kbps * 1000L + AUDIO_BPS) }
    }

    override fun availableCameras(): List<CameraOption> {
        val manager = cameraManager() ?: return emptyList()
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val front = mutableListOf<String>()
        val back = mutableListOf<String>()
        for (id in ids) {
            when (facingOf(manager, id)) {
                CameraCharacteristics.LENS_FACING_FRONT -> front.add(id)
                CameraCharacteristics.LENS_FACING_BACK -> back.add(id)
            }
        }
        val defaultId = back.firstOrNull() ?: ids.firstOrNull()
        val options = mutableListOf<CameraOption>()
        dedupByFocal(manager, front, defaultId).forEachIndexed { i, id ->
            val label = if (i == 0) {
                context.getString(R.string.stream_camera_front)
            } else {
                context.getString(R.string.stream_camera_front_numbered, i + 1)
            }
            options.add(CameraOption(id, label, true))
        }
        val backSorted = dedupByFocal(manager, back, defaultId).sortedBy { focalOf(manager, it) ?: Float.MAX_VALUE }
        backSorted.forEachIndexed { i, id ->
            options.add(CameraOption(id, backLabel(i, backSorted.size), false))
        }
        options.add(CameraOption(USB_CAMERA_ID, "USB", false))
        return options
    }

    override suspend fun switchCamera(cameraId: String): Result<Unit> {
        // streamer ещё не создан — источник поставит prepare() по desired-камере (initialCameraId),
        // поэтому это не ошибка: desired будет учтён, откатывать currentCamera не нужно
        val current = streamer ?: return Result.success(Unit)
        return streamerLock.withLock {
            runCatching { current.setVideoSource(sourceFactory(cameraId)) }
                .map { }
                .onFailure { Log.w("StreamCamera", "switchCamera($cameraId): $it") }
        }
    }

    private fun sourceFactory(cameraId: String): IVideoSourceInternal.Factory = if (cameraId == USB_CAMERA_ID) {
        UvcVideoSourceFactory()
    } else {
        CameraXVideoSourceFactory(cameraId, overlayCompositor, shaders)
    }

    /**
     * Поворот, при котором StreamPack оставляет кадр горизонтальным.
     *
     * Библиотека не отдаёт в энкодер то разрешение, что мы задали: перед configure она гоняет его
     * через [rotateFromNaturalOrientation] и, если targetRotation считается портретным, делает
     * portraitize — наши 1920x1080 превращаются в 1080x1920, и в эфир уходит вертикальный кадр с
     * другим соотношением сторон. По умолчанию targetRotation = displayRotation, то есть зависит от
     * того, как физически лежал телефон в момент создания стримера (активити залочена в landscape,
     * но displayRotation читает поворот дисплея, а не активити). Отсюда и «иногда горизонтально,
     * иногда повёрнуто на 90».
     *
     * Фиксируем landscape навсегда. Не константой ROTATION_90: она горизонтальна только у устройств
     * с портретной натуральной ориентацией (телефоны), а у планшетов натуральная — landscape, и там
     * ROTATION_90 дал бы ровно обратный эффект.
     */
    private fun landscapeRotation(): Int =
        if (context.isNaturalToPortrait) Surface.ROTATION_90 else Surface.ROTATION_0

    private fun cameraManager(): CameraManager? = context.getSystemService(CameraManager::class.java)

    private fun defaultCameraId(): String {
        val manager = cameraManager() ?: return "0"
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val back = ids.firstOrNull { facingOf(manager, it) == CameraCharacteristics.LENS_FACING_BACK }
        return back ?: ids.firstOrNull() ?: "0"
    }

    private fun facingOf(manager: CameraManager, id: String): Int? = runCatching {
        manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
    }.getOrNull()

    private fun focalOf(manager: CameraManager, id: String): Float? = runCatching {
        manager.getCameraCharacteristics(id)
            .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.minOrNull()
    }.getOrNull()

    private fun dedupByFocal(manager: CameraManager, ids: List<String>, preferId: String?): List<String> {
        val ordered = ids.sortedByDescending { it == preferId }
        val seen = HashSet<Int>()
        val out = mutableListOf<String>()
        for (id in ordered) {
            val key = focalOf(manager, id)?.let { (it * 10).toInt() } ?: (-1 - out.size)
            if (seen.add(key)) out.add(id)
        }
        return out.sortedBy { ids.indexOf(it) }
    }

    private fun backLabel(index: Int, count: Int): String = when {
        count <= 1 -> context.getString(R.string.stream_camera_main)
        count == 2 -> context.getString(if (index == 0) R.string.stream_camera_ultra else R.string.stream_camera_main)
        index == 0 -> context.getString(R.string.stream_camera_ultra)
        index == count - 1 -> context.getString(R.string.stream_camera_tele)
        index == 1 -> context.getString(R.string.stream_camera_main)
        else -> context.getString(R.string.stream_camera_main_numbered, index)
    }

    override suspend fun stopStream() {
        val current = streamer ?: return
        streamerLock.withLock {
            voice?.apply(Sparing.None)
            voice?.resize?.reset()
            runCatching { current.stopStream() }
            runCatching { current.close() }
            appliedSettings = null
        }
    }

    override suspend fun release() = streamerLock.withLock {
        voice?.resize?.reset()
        runCatching { streamer?.release() }
        streamer = null
        sink = null
        voice = null
        appliedSettings = null
        appliedTarget = null
    }
}
