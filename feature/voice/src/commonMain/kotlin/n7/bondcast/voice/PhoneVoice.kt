package n7.bondcast.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import n7.bondcast.logging.Log

/** Звук, каким его отдала система. @param samples PCM s16le, моно, [rate] отсчётов в секунду. */
internal class PhoneSound(val samples: ByteArray, val rate: Int)

/** Голос самого телефона: по-русски, если такой есть, иначе какой есть. */
internal fun interface PhoneVoice {
    /** null — голоса нет. Отмена обрывает и всё за собой убирает. */
    suspend fun say(phrase: String): PhoneSound?
}

/** Фразы по одной. */
internal class PhoneVoiceWithMutex(private val origin: PhoneVoice) : PhoneVoice {

    private val turn = Mutex()

    override suspend fun say(phrase: String): PhoneSound? = turn.withLock { origin.say(phrase) }
}

/** Ошибки системы кончаются здесь: без голоса донат всё равно покажут. */
internal class PhoneVoiceWithLogging(private val origin: PhoneVoice) : PhoneVoice {

    override suspend fun say(phrase: String): PhoneSound? = try {
        origin.say(phrase).also {
            Log.i(TAG, if (it == null) "у телефона голоса нет" else "голос телефона прочёл, ${it.samples.size / 2 * 1_000L / it.rate} мс")
        }
    } catch (e: CancellationException) {
        Log.i(TAG, "голос телефона оборван")
        throw e
    } catch (e: Exception) {
        // текста ошибки нет: в нём могла бы оказаться сама фраза
        Log.w(TAG, "голос телефона сломался: ${e::class.simpleName}")
        null
    }
}
