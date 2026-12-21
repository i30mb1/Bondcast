package n7.bondcast.stream

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import io.github.thibaultbee.streampack.core.elements.data.Extra
import io.github.thibaultbee.streampack.core.elements.data.Frame
import io.github.thibaultbee.streampack.core.elements.utils.extensions.extra
import io.github.thibaultbee.streampack.core.elements.utils.extensions.removePrefixes
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Свой кодер видео другого размера рядом со штатным кодером StreamPack. Тот на ходу размер не меняет: StreamPack запрещает
 * новую настройку посреди эфира, а перезапуск эфира рвёт картинку и звук. Этот берёт кадры с той же картинки (см.
 * [PictureTargets]) и отдаёт готовые кадры в ту же упаковку, см. [MuxerWithResize].
 *
 * Работает в своём потоке. Первый кадр — ключевой, с описанием нового размера: так кодеры Android начинают всегда.
 *
 * @param format настройка кодера, как у штатного, но со своим размером
 * @param codecName тот же кодер, что у штатного: у другого своё качество и своя задержка
 * @param onFrame готовый кадр; зовётся из потока кодера, кадр надо закрыть
 * @param onFailed кодер сломался, его надо убрать
 */
internal class SideVideoEncoder(
    val id: Int,
    format: MediaFormat,
    codecName: String,
    private val onFrame: (SideVideoEncoder, Frame) -> Unit,
    private val onFailed: (SideVideoEncoder, Throwable) -> Unit,
) {
    private val thread = HandlerThread("side-video-$id").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec = MediaCodec.createByCodecName(codecName)
    private val closed = AtomicBoolean(false)
    private var lastPtsUs = 0L

    /** Описание потока (VPS/SPS/PPS), известно с первой смены формата. */
    @Volatile
    private var extraBuffers: List<ByteBuffer>? = null

    @Volatile
    private var outputFormat: MediaFormat? = null

    /** Куда рисовать кадры для этого кодера. */
    val surface: Surface

    init {
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        codec.setCallback(Callback(), handler)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (t: Throwable) {
            runCatching { codec.release() }
            thread.quitSafely()
            throw t
        }
    }

    fun setBitrate(bps: Int) {
        if (closed.get()) return
        runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) }) }
    }

    /** Освободить кодер. Звать, когда в его поверхность уже не рисуют, см. [PictureTargets.remove]. */
    fun close() {
        if (closed.getAndSet(true)) return
        handler.post {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { surface.release() }
            thread.quitSafely()
            Log.i(TAG, "свой кодер $id освобождён")
        }
    }

    private inner class Callback : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            outputFormat = format
            extraBuffers = format.extra
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed.get()) return
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            val format = outputFormat
            if (config || info.size <= 0 || format == null) {
                codec.releaseOutputBuffer(index, false)
                return
            }
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            // как у StreamPack: время только растёт
            val pts = if (info.presentationTimeUs <= lastPtsUs) lastPtsUs + 1 else info.presentationTimeUs
            lastPtsUs = pts
            val buffer = requireNotNull(codec.getOutputBuffer(index))
            buffer.position(info.offset).limit(info.offset + info.size)
            val prefixes = extraBuffers
            val raw = if (key && prefixes != null) buffer.removePrefixes(prefixes.map { it.duplicate() }) else buffer
            val extra = if (key) prefixes?.let { list -> Extra(list.map { it.duplicate() }) } else null
            val released = AtomicBoolean(false)
            val frame = SideFrame(raw, pts, key, extra, format) {
                if (!released.getAndSet(true) && !closed.get()) runCatching { codec.releaseOutputBuffer(index, false) }
            }
            runCatching { onFrame(this@SideVideoEncoder, frame) }.onFailure {
                frame.close()
                Log.w(TAG, "кадр своего кодера $id не ушёл: $it")
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.w(TAG, "свой кодер $id сломался: $e")
            onFailed(this@SideVideoEncoder, e)
        }
    }

    private class SideFrame(
        override val rawBuffer: ByteBuffer,
        override val ptsInUs: Long,
        override val isKeyFrame: Boolean,
        override val extra: Extra?,
        override val format: MediaFormat,
        private val onClose: () -> Unit,
    ) : Frame {
        override val dtsInUs: Long? = null

        override fun close() = onClose()
    }

    private companion object {
        const val TAG = "LiveResize"
    }
}
