package n7.bondcast.alerts

import n7.bondcast.memes.ViewerMessage
import n7.bondcast.memes.ViewerMessages

/** Что показать и прочесть для пробы, на языке телефона. */
public data class MessageSample(val name: String, val text: String)

/** Сообщение — это донат без суммы. Зовут из одного потока, как и [speeches]. */
internal class ViewerMessagesImpl(
    private val player: DonationPlayer,
    private val speeches: DonationSpeeches,
    private val sample: suspend () -> MessageSample,
) : ViewerMessages {

    private var last = 0L

    override fun of(userName: String, text: String): ViewerMessage? {
        val clean = cleanText(text, MESSAGE_LIMIT)
        val isOnlyStars = STARS in clean && clean.none(Char::isLetterOrDigit)
        return if (clean.isBlank() || isOnlyStars) null else message(cleanText(userName, NAME_LIMIT), clean)
    }

    override suspend fun sample(): ViewerMessage = sample.invoke().let { message(it.name, it.text) }

    private fun message(name: String, text: String): ViewerMessage =
        Message(CleanDonation(id = ++last, name = name, amount = "", aloud = "", text = text, isVoice = false))

    private inner class Message(private val content: CleanDonation) : ViewerMessage {

        private var show: DonationShow? = null
        override val durationMs: Long get() = show?.durationMs ?: player.guessMs(content)
        override val isDelivered: Boolean get() = show?.let { it.isCardUp || it.isSpoken } == true

        override fun prepare() {
            speeches.of(content)
        }

        override suspend fun play(volume: Float, withCard: Boolean, withChime: Boolean) {
            player.show(content, withCard, withChime).also { show = it }.play(volume)
            check(isDelivered) { "нет ни голоса, ни карточки" }
        }

        override fun close() = speeches.drop(content.id)
    }
}
