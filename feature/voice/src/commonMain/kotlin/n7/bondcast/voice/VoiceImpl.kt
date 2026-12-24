package n7.bondcast.voice

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Сначала компьютер стримера, не вышло — голос телефона. @param work здесь считается звук. */
internal class VoiceImpl(
    private val computer: ComputerVoice,
    private val phone: PhoneVoice,
    private val work: CoroutineDispatcher,
) : Voice {

    override suspend fun say(name: String, text: String): ByteArray? = withContext(work) {
        val who = name.withoutStars()
        val what = text.withoutStars()
        if (who.isEmpty() && what.isEmpty()) return@withContext null
        when (val reply = computer.say(who, what)) {
            is ComputerReply.Sound -> reply.samples
            ComputerReply.Silence -> null
            is ComputerReply.Unavailable -> byPhone(who, what)
        }?.let { if (it.size > MAX_BYTES) it.copyOf(MAX_BYTES) else it }
    }

    private suspend fun byPhone(name: String, text: String): ByteArray? {
        val phrase = listOf(name, text).map { it.forPhone() }.filter { it.isNotEmpty() }.joinToString(": ")
        if (phrase.none { it.isLetterOrDigit() }) return null
        return withTimeoutOrNull(PHONE_WAITS_MS) { phone.say(phrase) }?.forStage()
    }

    private companion object {
        /** Своему голосу хватает секунды; больше — движок завис. */
        const val PHONE_WAITS_MS = 8_000L
        const val MAX_BYTES = (MAX_SPEECH_MS * STAGE_RATE / 1_000 * 2).toInt()
    }
}
