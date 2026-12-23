package n7.bondcast.stream

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.annotation.RequiresPermission
import io.github.thibaultbee.streampack.core.elements.sources.audio.AudioSourceConfig
import io.github.thibaultbee.streampack.core.elements.sources.audio.IAudioSourceInternal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer

/**
 * Микрофон, у которого время куска — это время его первого отсчёта, см. [SoundClock]. Всё остальное как у штатного
 * MicrophoneSource из StreamPack 3.2.0: тот же микрофон, буфер, подавление эха и шума. Унаследоваться от него нельзя, он закрыт.
 */
internal class MicrophoneOnTime : IAudioSourceInternal {
    private var record: AudioRecord? = null
    private var effects: List<AudioEffect> = emptyList()
    private var bufferBytes = 0
    private var frameBytes = 0
    private var sampleRate = 0
    private var exact = false
    private var chunks = 0

    /** Счёт отсчётов у системы начинается с каждого запуска записи, поэтому и часы каждый раз новые. */
    @Volatile
    private var clock: SoundClock? = null
    private val timestamp = AudioTimestamp()

    private val _isStreamingFlow = MutableStateFlow(false)
    override val isStreamingFlow: StateFlow<Boolean> = _isStreamingFlow.asStateFlow()

    override val minBufferSize: Int
        get() = bufferBytes.also { check(it > 0) { "microphone is not configured" } }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override suspend fun configure(config: AudioSourceConfig) {
        check(!isRecording) { "microphone is already recording" }
        release()
        val format = AudioFormat.Builder()
            .setEncoding(config.byteFormat)
            .setSampleRate(config.sampleRate)
            .setChannelMask(config.channelConfig)
            .build()
        val size = AudioRecord.getMinBufferSize(config.sampleRate, config.channelConfig, config.byteFormat)
        require(size > 0) { "microphone does not support $config: $size" }
        val record = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(size)
            .setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            .build()
        this.record = record
        require(record.state == AudioRecord.STATE_INITIALIZED) { "microphone is not initialized: $config" }
        bufferBytes = size
        frameBytes = format.frameSizeInBytes
        sampleRate = config.sampleRate
        effects = listOfNotNull(
            effect { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId) else null },
            effect { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId) else null },
        )
    }

    // без подавления шума эфир всё равно нужен
    private fun effect(create: () -> AudioEffect?): AudioEffect? =
        runCatching(create).onFailure { Log.w(TAG, "обработка микрофона не создалась", it) }.getOrNull()

    override suspend fun startStream() {
        if (isRecording) return
        val record = requireNotNull(record) { "microphone is not configured" }
        effects.forEach { it.enabled = true }
        clock = SoundClock(sampleRate)
        exact = false
        chunks = 0
        record.startRecording()
        _isStreamingFlow.value = true
    }

    override suspend fun stopStream() {
        if (!isRecording) return
        record?.stop()
        effects.forEach { it.enabled = false }
        _isStreamingFlow.value = false
    }

    override fun release() {
        _isStreamingFlow.value = false
        effects.forEach { it.release() }
        effects = emptyList()
        record?.release()
        record = null
    }

    override fun fillAudioFrame(buffer: ByteBuffer): Long {
        val record = requireNotNull(record) { "microphone is not configured" }
        val clock = requireNotNull(clock) { "microphone is not started" }
        check(isRecording) { "microphone is not recording" }
        val bytes = record.read(buffer, buffer.remaining())
        require(bytes > 0) { "microphone read failed: $bytes" }
        chunks++
        return clock.next(bytes / frameBytes, mark(record), System.nanoTime())
    }

    private fun mark(record: AudioRecord): SoundMark? {
        if (record.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) != AudioRecord.SUCCESS) return null
        // кодер держится за самую позднюю метку: чем позже первый ответ, тем меньше выигрыш
        if (!exact) Log.i(TAG, "время звука от микрофона, а не от часов, с куска $chunks")
        exact = true
        return SoundMark(timestamp.framePosition, timestamp.nanoTime)
    }

    private val isRecording: Boolean
        get() = record?.recordingState == AudioRecord.RECORDSTATE_RECORDING

    class Factory : IAudioSourceInternal.Factory {
        override suspend fun create(context: Context): IAudioSourceInternal = MicrophoneOnTime()
        override fun isSourceEquals(source: IAudioSourceInternal?): Boolean = source is MicrophoneOnTime
    }

    private companion object {
        const val TAG = "MicrophoneOnTime"
    }
}
