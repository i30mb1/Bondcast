package n7.bondcast.stream

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import android.util.Size
import io.github.thibaultbee.streampack.core.elements.encoders.IEncoder
import io.github.thibaultbee.streampack.core.elements.encoders.VideoCodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

/**
 * Смена размера кадра посреди эфира без переподключения и без дыры в звуке.
 *
 * StreamPack 3.2.0 настройку видео посреди эфира не меняет («Can't change video configuration while streaming»), а остановка с
 * перенастройкой стоит 0,9 с без картинки и 0,25 с без звука: камера перезапускается вместе с кодером. Поэтому камера и штатный
 * кодер остаются как были. Для меньшего размера рядом поднимается свой кодер ([SideVideoEncoder]) с тем же кодеком, битрейтом и
 * интервалом ключевых кадров, обработчик кадров со следующего кадра рисует картинку в него ([PictureTargets.drawTo]), и с его
 * первого (ключевого) кадра в эфир идёт он ([ResizeSwitch]); штатный в это время стоит без кадров. Обратно к полному размеру —
 * так же: штатный просят начать с ключевого и снова кормят кадрами. Соединение SRT/SRTLA, упаковка, номер дорожки и звук этого
 * не замечают. Замер 21.12.2026 на A024: стык ровно в один кадр (41,7 мс при 24 к/с), звук без дыр, после 48 смен подряд кодеков
 * столько же, сколько было.
 */
internal class LiveResize(private val targets: PictureTargets) {
    private val switch = ResizeSwitch()
    private val encoders = ConcurrentHashMap<Int, SideVideoEncoder>()
    private val sizes = ConcurrentHashMap<Int, Size>()
    private val lock = Mutex()
    private var nextId = 1

    /** Кто в эфире: [ResizeSwitch.MAIN] или номер своего кодера. */
    private val live = MutableStateFlow(ResizeSwitch.MAIN)

    @Volatile
    private var bitrateBps = 0

    @Volatile
    private var mainEncoder: IEncoder? = null

    /** Когда началась текущая смена, для журнала. */
    @Volatile
    private var startedAt = 0L

    /** Кадр, который уходит в эфир; null — кодер ещё не подключён. */
    val liveSize: Size? get() = sizes[live.value] ?: targets.mainSize

    private lateinit var muxer: MuxerWithResize

    /** Упаковка, через которую пойдут кадры всех кодеров. Зовётся один раз, до эфира. */
    fun wrap(origin: IMuxerInternal): IMuxerInternal = MuxerWithResize(origin, switch, ::onSwitched).also { muxer = it }

    /**
     * Перейти на кадр высотой [height] (полная высота и больше — штатный кодер). @return кадр, который теперь в эфире; null —
     * новый кодер не поднялся или не дал ключевого кадра за [WAIT_MS], в эфире остался прежний.
     */
    suspend fun resize(height: Int, config: VideoCodecConfig, main: IEncoder, cbr: Boolean): Size? = lock.withLock {
        mainEncoder = main
        val full = targets.mainSize ?: return@withLock null
        startedAt = SystemClock.elapsedRealtime()
        val wanted = if (height >= minOf(full.width, full.height)) {
            if (switch.current == ResizeSwitch.MAIN) return@withLock full
            // штатный простаивал: начать он должен с ключевого, иначе его кадры ссылаются на картинку минутной давности
            runCatching { if (bitrateBps > 0) main.bitrate = bitrateBps }
            main.requestKeyFrame()
            switch.begin(ResizeSwitch.MAIN)?.let(::retire)
            targets.drawTo = null
            ResizeSwitch.MAIN
        } else {
            val size = scaled(full, height, main)
            if (sizes[switch.current] == size) return@withLock size
            val encoder = runCatching {
                SideVideoEncoder(nextId++, sideFormat(config, size, cbr), main.info.name, { enc, frame -> muxer.writeSide(enc.id, frame) }, ::onFailed)
            }.getOrElse {
                Log.w(TAG, "свой кодер ${size.width}x${size.height} не поднялся: $it")
                return@withLock null
            }
            encoders[encoder.id] = encoder
            sizes[encoder.id] = size
            targets.add(encoder.surface)
            switch.begin(encoder.id)?.let(::retire)
            targets.drawTo = encoder.surface
            Log.i(TAG, "свой кодер ${encoder.id}: ${size.width}x${size.height}, поднят за ${SystemClock.elapsedRealtime() - startedAt} мс")
            encoder.id
        }
        // отказ — под замком переключателя: ключевой кадр, пришедший между таймаутом и отказом, иначе включил бы новый кодер, а
        // рисовать мы вернулись бы в прежний, и видео встало бы
        val done = withTimeoutOrNull(WAIT_MS) { live.first { it == wanted } } != null || switch.giveUp(wanted)
        if (!done) {
            Log.w(TAG, "смена на $height не случилась за $WAIT_MS мс, остаётся прежний")
            backToCurrent(main)
            retire(wanted)
        }
        // не liveSize: onSwitched мог ещё не успеть отметить стык
        if (done) sizes[wanted] ?: full else null
    }

    fun setBitrate(bps: Int) {
        bitrateBps = bps
        encoders.values.forEach { it.setBitrate(bps) }
    }

    /** Эфир кончился или начался заново: следующий начнётся со штатного кодера полного размера. */
    fun reset() {
        switch.reset()
        live.value = ResizeSwitch.MAIN
        targets.drawTo = null
        encoders.keys.toList().forEach(::retire)
    }

    private fun onSwitched(retired: Int, now: Int) {
        val which = if (now == ResizeSwitch.MAIN) "штатный" else "свой $now"
        Log.i(TAG, "стык: в эфире $which, через ${SystemClock.elapsedRealtime() - startedAt} мс после просьбы")
        live.value = now
        retire(retired)
    }

    private fun onFailed(encoder: SideVideoEncoder, error: Throwable) {
        // сломался тот, что в эфире: вернуть штатный, иначе картинка встанет
        if (switch.current == encoder.id) {
            mainEncoder?.requestKeyFrame()
            switch.begin(ResizeSwitch.MAIN)
            targets.drawTo = null
        } else if (switch.next == encoder.id) {
            switch.cancel()
            targets.drawTo = encoders[switch.current]?.surface
        }
        retire(encoder.id)
    }

    /** Смена не вышла: кормить снова того, кто в эфире. Его кадры продолжают прежний поток, зритель увидит лишь паузу. */
    private fun backToCurrent(main: IEncoder) {
        val current = switch.current
        targets.drawTo = if (current == ResizeSwitch.MAIN) null else encoders[current]?.surface
        if (targets.drawTo == null && current != ResizeSwitch.MAIN) main.requestKeyFrame()
    }

    private fun retire(id: Int) {
        // штатный не освобождаем: он нужен для возврата и после эфира, его просто не кормят
        if (id == ResizeSwitch.MAIN) return
        sizes.remove(id)
        val encoder = encoders.remove(id) ?: return
        targets.remove(encoder.surface) { encoder.close() }
    }

    /** Та же настройка, что StreamPack даёт штатному (VideoCodecConfig.getFormat у него закрыт), со своим размером. */
    private fun sideFormat(config: VideoCodecConfig, size: Size, cbr: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(config.mimeType, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, if (bitrateBps > 0) bitrateBps else config.startBitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, config.gopDurationInS)
            setInteger(MediaFormat.KEY_PROFILE, config.profile)
            setInteger(MediaFormat.KEY_LEVEL, config.level)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (cbr) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }

    /** Кадр той же формы, что у штатного, высотой [height]; стороны кратны тому, что кодер умеет. */
    private fun scaled(full: Size, height: Int, main: IEncoder): Size {
        val factor = height.toDouble() / minOf(full.width, full.height)
        val caps = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.first { it.name == main.info.name }
                .getCapabilitiesForType(main.mimeType).videoCapabilities
        }.getOrNull()
        val alignW = caps?.widthAlignment ?: 2
        val alignH = caps?.heightAlignment ?: 2
        fun fit(side: Int, align: Int) = maxOf(align, (side * factor / align).roundToInt() * align)
        var size = Size(fit(full.width, alignW), fit(full.height, alignH))
        if (caps != null && !caps.isSizeSupported(size.width, size.height)) size = Size(fit(full.width, 16), fit(full.height, 16))
        return size
    }

    private companion object {
        const val TAG = "LiveResize"
        const val WAIT_MS = 1_500L
    }
}
