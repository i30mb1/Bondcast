package n7.bondcast.stream

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Второй кодер AAC рядом со штатным. У самого штатного битрейт на ходу не поменять: кодеры Android просьбу принимают и не
 * выполняют (проверено на c2.android.aac.encoder), а перезапуск — это дыра в звуке.
 *
 * Живёт, только пока нужен тонкий звук, и работает в своём потоке: эфир его не ждёт.
 *
 * @param codecName тот же кодек, что у штатного: у другого своя задержка, и на стыке был бы щелчок.
 * @param onFrame готовые кадры по порядку, каждый с номером своего куска звука; зовётся из потока кодера.
 * @param onFailed кодер не поднялся или сломался, дальше пойдёт обычный звук.
 */
internal class ThinAudioEncoder(
    private val codecName: String,
    private val sampleRate: Int,
    private val channels: Int,
    /** Описание звука у штатного кодера. Не совпадёт — зрителю пришлось бы менять декодер, поэтому тогда не начинаем. */
    private val description: ByteArray?,
    private val onFrame: (number: Long, ByteArray) -> Unit,
    private val onFailed: () -> Unit,
) {
    private val thread = HandlerThread("thin-audio", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val handler = Handler(thread.looper)
    private val info = MediaCodec.BufferInfo()
    private var codec: MediaCodec? = null
    private var failed = false
    private val pace = ThinPace()

    /** Самый свежий кусок звука: по нему видно, насколько кодер отстал. */
    @Volatile
    private var newest = 0L

    init {
        handler.post { guard { codec = start() } }
    }

    fun feed(number: Long, pcm: ByteArray, ptsUs: Long) {
        newest = number
        handler.post {
            guard {
                val codec = codec ?: return@guard
                if (!pace.take(number, newest)) return@guard
                mixToCentre(pcm)
                val index = freeInput(codec)
                requireNotNull(codec.getInputBuffer(index)).put(pcm)
                codec.queueInputBuffer(index, 0, pcm.size, ptsUs, 0)
                drain(codec)
            }
        }
    }

    /** Телефон под нагрузкой отдаёт звук пачками, а входов у кодера всего несколько: кусок терять нельзя, собьётся счёт кадров. */
    private fun freeInput(codec: MediaCodec): Int {
        repeat(INPUT_ATTEMPTS) {
            val index = codec.dequeueInputBuffer(INPUT_WAIT_US)
            if (index >= 0) return index
            drain(codec)
        }
        error("encoder does not take input")
    }

    fun close() {
        handler.post { stop() }
        thread.quitSafely()
    }

    private fun start(): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, THIN_AUDIO_KBPS * 1000)
        return MediaCodec.createByCodecName(codecName).also {
            codec = it
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
        }
    }

    private fun drain(codec: MediaCodec) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                checkDescription(codec.outputFormat.getByteBuffer("csd-0"))
                continue
            }
            if (index < 0) return
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (!config && info.size > 0) {
                val buffer = requireNotNull(codec.getOutputBuffer(index))
                buffer.position(info.offset).limit(info.offset + info.size)
                val frame = ByteArray(info.size).also(buffer::get)
                pace.onFrame()?.let { onFrame(it, frame) }
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    private fun checkDescription(own: ByteBuffer?) {
        if (description == null || own == null) return
        val bytes = ByteArray(own.remaining()).also(own.duplicate()::get)
        check(bytes.contentEquals(description)) { "audio description differs" }
    }

    /**
     * Оба канала — одно и то же: стерео остаётся в заголовке, но битов на разницу каналов не уходит. Речь на шумной улице
     * от этого заметно разборчивее при том же размере.
     */
    private fun mixToCentre(pcm: ByteArray) {
        if (channels != 2) return
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (i in 0 until samples.limit() - 1 step 2) {
            val mean = ((samples.get(i) + samples.get(i + 1)) / 2).toShort()
            samples.put(i, mean)
            samples.put(i + 1, mean)
        }
    }

    private fun guard(block: () -> Unit) {
        if (failed) return
        runCatching(block).onFailure {
            failed = true
            Log.w(TAG, "тонкий звук не вышел, идёт обычный: $it")
            stop()
            onFailed()
        }
    }

    private fun stop() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }

    private companion object {
        const val TAG = "ThinAudio"
        const val INPUT_WAIT_US = 20_000L
        const val INPUT_ATTEMPTS = 50
    }
}
