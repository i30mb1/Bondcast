package n7.bondcast.memes

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Громкость мультимедиа телефона — та, что крутят боковыми кнопками. */
internal interface PhoneVolume {
    /** Можно ли сейчас менять громкость динамика. Надеты наушники — нельзя: поменялась бы их громкость, а не его. */
    val isSpeakers: Boolean
    val max: Int
    var level: Int
}

/**
 * Насколько громко играет мем, решают в панели, поэтому на время мема телефон выкручен на полную, а потом всё как было.
 */
internal class MemeSpeakerAtFullVolume(private val speaker: MemeSpeaker, private val phone: PhoneVolume) : MemeSpeaker by speaker {

    private val turn = Mutex()

    /** Что вернуть. Остаётся до следующего мема, если посреди этого надели наушники. */
    private var before: Int? = null

    override suspend fun play(sound: WavSound, volume: Float, clock: MemeClock): Unit = turn.withLock {
        try {
            if (phone.isSpeakers) {
                // не на полной — значит, громкость с тех пор выбрал человек
                if (before == null || phone.level != phone.max) before = phone.level
                if (phone.level != phone.max) phone.level = phone.max
            }
            speaker.play(sound, volume, clock)
        } finally {
            val old = before
            if (old != null && phone.isSpeakers) {
                if (phone.level != old) phone.level = old
                before = null
            }
        }
    }
}
