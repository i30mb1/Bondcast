package n7.bondcast.memes

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import n7.bondcast.logging.Log
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.AVAudioSessionPortOverrideNone
import platform.AVFAudio.AVAudioSessionPortOverrideSpeaker
import platform.AVFAudio.currentRoute
import platform.AVFAudio.outputVolume
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.create

/**
 * Встроенный динамик iPhone: в эфир мем попадает только через микрофон, поэтому и при надетых наушниках играет он.
 *
 * Громкость телефона iOS менять не даёт — только узнать. Чем она ниже, тем сильнее поднимаем сам звук ([louderWav]).
 *
 * Сессию звука в эфире держит мост к камере (HaishinMediaBridge): её категорию не трогаем.
 *
 * @param thread по одному делу за раз: только он трогает звук.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosSpeaker(private val time: NanoTime, private val thread: CoroutineDispatcher) : MemeSpeaker {

    private val session = AVAudioSession.sharedInstance()
    private val turn = Mutex()

    /** В эфире динамик и так открыт: сессия звука работает всё время. */
    override fun keepOpen(on: Boolean) = Unit

    override suspend fun play(sound: WavSound, volume: Float, clock: MemeClock): Unit = withContext(thread) {
        turn.withLock {
            val asked = time.now()
            val isOnAir = session.category == AVAudioSessionCategoryPlayAndRecord
            // проба вне эфира. Иначе её глушил бы переключатель «без звука», а музыка человека обрывалась бы
            if (!isOnAir) openForTry()
            val isTurned = isOnAir && !isFromSpeaker()
            // вместе с динамиком система берёт и встроенный микрофон: гарнитура в ухе мема бы не услышала
            if (isTurned) session.overrideOutputAudioPort(AVAudioSessionPortOverrideSpeaker, null)
            try {
                val wav = sound.louderWav(MAX_BOOST_DB * (1 - session.outputVolume))
                val player = AVAudioPlayer(data = wav.toData(), error = null)
                player.volume = volume
                try {
                    check(player.play()) { "динамик не начал играть" }
                    if (isOnAir && !isFromSpeaker()) Log.w(TAG, "мем играет не из динамика телефона")
                    follow(player, sound, asked, clock)
                } finally {
                    player.stop()
                }
            } finally {
                if (isTurned) session.overrideOutputAudioPort(AVAudioSessionPortOverrideNone, null)
            }
        }
    }

    private suspend fun follow(player: AVAudioPlayer, sound: WavSound, asked: Long, clock: MemeClock) {
        val total = sound.frames * SECOND_NS / WavSound.SAMPLE_RATE
        var played = 0L
        var movedAt = asked
        while (true) {
            delay(if (played == 0L) START_POLL_MS else POLL_MS)
            val isPlaying = player.playing
            val position = (player.currentTime * SECOND_NS).toLong()
            val now = time.now()
            if (!isPlaying) {
                // доиграв, проигрыватель отматывается в начало. То же видно, когда его прервал звонок, — различаем по времени
                val isWhole = now - (if (clock.isRunning) clock.startedAt else asked) >= total - TAIL_NS
                check(isWhole) { "звук прервала система" }
                if (!clock.isRunning) clock.start(asked)
                return
            }
            if (position != played) {
                played = position
                movedAt = now
                clock.start((now - position).coerceAtLeast(asked))
            } else {
                check(now - movedAt < STALL_NS) { "динамик молчит" }
            }
        }
    }

    private fun openForTry() {
        session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionCategoryOptionMixWithOthers, null)
        session.setActive(true, null)
    }

    private fun isFromSpeaker(): Boolean {
        val outputs = session.currentRoute.outputs.filterIsInstance<AVAudioSessionPortDescription>()
        return outputs.isNotEmpty() && outputs.all { it.portType == AVAudioSessionPortBuiltInSpeaker }
    }

    private fun ByteArray.toData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

    private companion object {
        const val TAG = "Memes"

        /** При громкости на нуле. Больше — мем превращается в кашу: файлы панель уже выровняла почти до предела. */
        const val MAX_BOOST_DB = 9f
        const val SECOND_NS = 1_000_000_000L
        const val START_POLL_MS = 4L
        const val POLL_MS = 40L
        const val STALL_NS = 1_000_000_000L
        const val TAIL_NS = 300_000_000L
    }
}
