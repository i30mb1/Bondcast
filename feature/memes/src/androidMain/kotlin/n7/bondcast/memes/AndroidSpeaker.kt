package n7.bondcast.memes

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import n7.bondcast.logging.Log

/**
 * Встроенный динамик через `AudioTrack` — даже если надеты наушники: в эфир мем попадает только через микрофон.
 *
 * Во время эфира дорожка открыта заранее: на старте остаётся скопировать звук и нажать «играть».
 *
 * @param thread один поток с высоким приоритетом: только он трогает дорожку.
 */
internal class AndroidSpeaker(
    context: Context,
    private val time: NanoTime,
    private val thread: CoroutineDispatcher,
) : MemeSpeaker {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val turn = Mutex()
    private val stamp = AudioTimestamp()
    private var opened: AudioTrack? = null
    private var staysOpen = false

    override fun keepOpen(on: Boolean) {
        CoroutineScope(thread).launch {
            staysOpen = on
            turn.withLock {
                // пока ждали конца мема, решение могли поменять
                if (!staysOpen) drop() else runCatching { open() }.onFailure { Log.w(TAG, "динамик не открылся", it) }
            }
        }
    }

    override suspend fun play(sound: WavSound, volume: Float, clock: MemeClock): Unit = withContext(thread) {
        turn.withLock {
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) Log.w(TAG, "громкость мультимедиа в телефоне на нуле: мема не слышно")
            val asked = time.now()
            try {
                val tape = Tape(sound, open().also(::aim))
                // службу звука могли перезапустить, пока дорожка ждала: открываем новую
                val ready = if (tape.fill()) tape else Tape(sound, reopen()).also { check(it.fill()) { "дорожка не принимает звук" } }
                ready.track.setVolume(volume)
                ready.track.play()
                follow(ready, asked, clock)
            } finally {
                // очищенная дорожка готова к следующему мему
                val isClean = runCatching {
                    opened?.pause()
                    opened?.flush()
                }.isSuccess
                if (!isClean || !staysOpen) drop()
            }
        }
    }

    private suspend fun follow(tape: Tape, asked: Long, clock: MemeClock) {
        val track = tape.track
        var played = 0
        var movedAt = asked
        while (played < tape.soundFrames) {
            delay(if (played == 0) START_POLL_MS else POLL_MS)
            check(tape.fill()) { "дорожка потеряна" }
            val head = track.playbackHeadPosition
            val now = time.now()
            if (head != played) {
                if (played == 0) checkRoute(track)
                played = head
                movedAt = now
                clock.start(startOf(track, head, now, asked))
            } else {
                check(now - movedAt < STALL_NS) { "динамик молчит" }
            }
        }
    }

    /** Когда зазвучал первый отсчёт. Точное время система знает не сразу, до этого — по счётчику проигранного. */
    private fun startOf(track: AudioTrack, head: Int, now: Long, asked: Long): Long {
        val isExact = track.getTimestamp(stamp) && stamp.nanoTime >= asked && stamp.framePosition in 1..head.toLong()
        val start = if (isExact) stamp.nanoTime - nanosOf(stamp.framePosition) else now - nanosOf(head.toLong())
        return start.coerceAtLeast(asked)
    }

    private fun nanosOf(frames: Long): Long = frames * 1_000_000_000 / WavSound.SAMPLE_RATE

    private fun checkRoute(track: AudioTrack) {
        val type = track.routedDevice?.type ?: return
        if (type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) Log.w(TAG, "мем играет не из динамика телефона, устройство $type")
    }

    private fun open(): AudioTrack = opened ?: AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(WavSound.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        // без этого музыка идёт через выход с большим запасом, а он начинает звучать заметно позже
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(BUFFER_BYTES)
        .build()
        .also {
            opened = it
            aim(it)
        }

    /**
     * Динамик называем, только когда звук мог бы уйти в наушники: от этого система открывает дорожку заново, и мем начинается
     * позже. Наушники могли надеть и после открытия, поэтому зовём и перед каждым мемом.
     */
    private fun aim(track: AudioTrack) {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val speaker = if (outputs.all { it.type in OWN_OUTPUTS }) null else outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        if (track.preferredDevice?.id != speaker?.id) track.setPreferredDevice(speaker)
    }

    private fun reopen(): AudioTrack {
        drop()
        return open()
    }

    private fun drop() {
        opened?.release()
        opened = null
    }

    /**
     * Звук, за которым тянется тишина. Дорожка начинает играть только с полным буфером, а короткий звук его не заполнит; и
     * остаток короче порции микшера без хвоста остался бы недоигранным.
     */
    private class Tape(private val sound: WavSound, val track: AudioTrack) {

        val soundFrames: Int get() = sound.frames
        private val total = maxOf(sound.length + SILENCE.size, track.bufferSizeInFrames * WavSound.FRAME_BYTES)
        private var written = 0

        /** Долить, сколько влезет, не дожидаясь места. false — дорожки больше нет. */
        fun fill(): Boolean {
            while (written < total) {
                val soundLeft = sound.length - written
                val ask = if (soundLeft > 0) soundLeft else minOf(total - written, SILENCE.size)
                val count = if (soundLeft > 0) {
                    track.write(sound.bytes, sound.offset + written, ask, AudioTrack.WRITE_NON_BLOCKING)
                } else {
                    track.write(SILENCE, 0, ask, AudioTrack.WRITE_NON_BLOCKING)
                }
                if (count < 0) return false
                written += count
                if (count < ask) return true
            }
            return true
        }
    }

    private companion object {
        const val TAG = "Memes"

        /** Выходы самого телефона. Всё остальное — наушники, колонка или телевизор. */
        val OWN_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_TELEPHONY,
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
        )

        /** Полсекунды звука: телефон в эфире занят, и доливать вовремя получается не всегда. */
        const val BUFFER_BYTES = WavSound.SAMPLE_RATE * WavSound.FRAME_BYTES / 2
        const val START_POLL_MS = 4L
        const val POLL_MS = 40L
        const val STALL_NS = 1_000_000_000L

        /** 0,1 с. */
        val SILENCE = ByteArray(WavSound.SAMPLE_RATE * WavSound.FRAME_BYTES / 10)
    }
}
