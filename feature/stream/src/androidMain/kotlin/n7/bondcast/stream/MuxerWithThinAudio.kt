package n7.bondcast.stream

import android.media.AudioFormat
import android.util.Log
import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.data.RawFrame
import io.github.thibaultbee.streampack.core.elements.data.copy
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.CodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.composites.muxers.IMuxerInternal
import io.github.thibaultbee.streampack.core.elements.processing.audio.IProcessorAudioEffect
import java.nio.ByteBuffer

/**
 * Сжимает звук сильнее посреди эфира: берёт тот же звук с микрофона, прогоняет через второй кодер и подменяет готовые кадры
 * перед упаковкой, см. [ThinSwap]. Пока тонкий звук не нужен, кадры идут как шли.
 *
 * @param codecName имя штатного кодера звука; null — он ещё не создан.
 */
internal class MuxerWithThinAudio(
    private val origin: IMuxerInternal,
    private val codecName: () -> String?,
) : IMuxerInternal by origin, IProcessorAudioEffect {
    private val lock = Any()
    private val swap = ThinSwap<Frame>()
    private var audioPid = -1
    private var config: AudioCodecConfig? = null

    /** Описание звука штатного кодера: известно с его первого кадра. */
    private var description: ByteArray? = null
    private var encoder: ThinAudioEncoder? = null

    @Volatile
    private var wanted = false

    /** Сколько кусков звука ушло в штатный кодер с начала эфира: один кусок — один кадр на выходе. */
    @Volatile
    private var fed = 0L

    /** Куски не по кадру: номер куска уже не номер кадра, и на стыке был бы щелчок. */
    @Volatile
    private var uneven = false

    /** Последний отправленный кадр был тонким: просьба ещё не значит, что кодер поднялся. */
    @Volatile
    var thin = false
        private set

    /** Сколько обычных кадров подряд ушло, пока просили тонкие. */
    private var late = 0

    fun request(on: Boolean) {
        val old = synchronized(lock) {
            if (on == wanted) return
            wanted = on
            if (on) null else stopThin()
        }
        old?.close()
    }

    // с микрофона, из потока штатного кодера: ждать здесь нельзя
    override fun process(isMuted: Boolean, data: RawFrame): RawFrame {
        val number = fed++
        val pcm = data.rawBuffer.duplicate()
        if (pcm.remaining() != FRAME_BYTES) uneven = true
        if (!wanted || uneven) return data
        synchronized(lock) {
            if (!wanted) return data
            val encoder = encoder ?: createEncoder(number)?.also { encoder = it } ?: return data
            encoder.feed(number, ByteArray(FRAME_BYTES).also(pcm::get), data.timestampInUs)
        }
        return data
    }

    private fun createEncoder(first: Long): ThinAudioEncoder? {
        val config = config ?: return null
        val name = codecName() ?: return null
        val stereo16 = config.channelConfig == AudioFormat.CHANNEL_IN_STEREO && config.byteFormat == AudioFormat.ENCODING_PCM_16BIT
        if (!stereo16) return null
        val description = description ?: return null
        swap.useFrom(first + ThinPace.WARM_UP_FRAMES)
        return ThinAudioEncoder(
            codecName = name,
            sampleRate = config.sampleRate,
            channels = 2,
            description = description,
            onFrame = { number, frame -> synchronized(lock) { swap.onThin(number, frame) } },
            onFailed = { synchronized(lock) { swap.useFrom(null) } },
        )
    }

    private fun stopThin(): ThinAudioEncoder? {
        swap.useFrom(null)
        return encoder.also { encoder = null }
    }

    override fun write(frame: Frame, streamPid: Int) {
        if (streamPid != audioPid) return origin.write(frame, streamPid)
        val out = synchronized(lock) {
            if (description == null) description = frame.extra?.get { first().duplicate().let { ByteArray(it.remaining()).also(it::get) } }
            swap.onFull(if (wanted) frame.detach() else frame)
        }
        for (item in out) {
            val small = item.thin
            thin = small != null
            watchLate()
            if (small == null) {
                origin.write(item.frame, streamPid)
            } else {
                item.frame.use { origin.write(it.copy(rawBuffer = ByteBuffer.wrap(small)), streamPid) }
            }
        }
    }

    /** Экономии нет как раз тогда, когда она нужна, а по звуку этого не слышно: пусть будет видно в журнале. */
    private fun watchLate() {
        if (thin || !wanted) {
            if (late >= LATE_FRAMES) Log.i(TAG, "тонкий звук пошёл или больше не нужен, обычных кадров было $late")
            late = 0
        } else if (++late == LATE_FRAMES) {
            Log.w(TAG, "тонкий звук просят секунду, а идёт обычный")
        }
    }

    /** Своя копия: кадр подождёт в очереди, а буфер штатного кодера надо вернуть сразу — их всего несколько. */
    private fun Frame.detach(): Frame = use {
        val own = ByteArray(rawBuffer.remaining()).also(rawBuffer.duplicate()::get)
        copy(rawBuffer = ByteBuffer.wrap(own))
    }

    override fun addStreams(streamsConfig: List<CodecConfig>): Map<CodecConfig, Int> =
        origin.addStreams(streamsConfig).also { ids -> ids.forEach(::remember) }

    override fun addStream(streamConfig: CodecConfig): Int =
        origin.addStream(streamConfig).also { remember(streamConfig, it) }

    private fun remember(config: CodecConfig, pid: Int) {
        if (config !is AudioCodecConfig) return
        this.config = config
        audioPid = pid
        // кодер запустят сразу после этого: самое время начать счёт заново
        synchronized(lock) {
            description = null
            uneven = false
            fed = 0
            swap.reset()
        }.forEach { it.close() }
    }

    override fun stopStream() {
        val (left, old) = synchronized(lock) {
            wanted = false
            val old = stopThin()
            swap.reset() to old
        }
        old?.close()
        thin = false
        left.forEach { it.close() }
        origin.stopStream()
    }

    override fun close() = request(false)

    private companion object {
        /** Кадр AAC: 1024 отсчёта, два канала по 16 бит. */
        const val FRAME_BYTES = 4096
        const val TAG = "ThinAudio"

        /** Секунда звука на 44,1 кГц. */
        const val LATE_FRAMES = 43
    }
}
