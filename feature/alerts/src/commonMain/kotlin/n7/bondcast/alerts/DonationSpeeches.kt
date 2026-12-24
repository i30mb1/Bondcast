package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.settings.StreamSettings
import n7.bondcast.voice.Voice

/**
 * Голос для донатов: готовится заранее, пока донат ждёт и пока звенит перезвон. Держим только тех, кого назвала очередь: секунда
 * звука — почти сто килобайт, а компьютер читает не больше двух фраз разом. Зовут из потока [scope].
 *
 * @param settings здесь выключатель чтения.
 */
internal class DonationSpeeches(
    private val scope: CoroutineScope,
    private val voice: Voice,
    private val words: suspend () -> DonationWords,
    private val settings: StateFlow<StreamSettings>,
) {
    private val speeches = HashMap<Long, Deferred<ByteArray?>>()

    /** Голос этого доната; ещё не готовили — начинает. null — вслух не читаем. */
    fun of(donation: CleanDonation): Deferred<ByteArray?>? =
        if (settings.value.donationsVoice) speeches.getOrPut(donation.id) { scope.async { say(donation) } } else null

    /** Ждёт голос и играет его в [read]; выключили чтение — обрывает на полуслове. */
    suspend fun whileOn(read: suspend () -> Unit) = coroutineScope {
        val reading = launch { read() }
        val watching = launch {
            settings.first { !it.donationsVoice }
            reading.cancel()
        }
        reading.join()
        watching.cancel()
    }

    /** Остальных забыть, а начатое бросить: на компьютере освободится место. */
    fun keep(ids: Set<Long>) {
        speeches.entries.removeAll { (id, speech) -> (id !in ids).also { if (it) speech.cancel() } }
    }

    /** Этот голос больше не нужен. */
    fun drop(id: Long) {
        speeches.remove(id)?.cancel()
    }

    /** «Лена: 500 рублей: Привет!» Имя отдельно: ники компьютер читает по своим правилам. */
    private suspend fun say(donation: CleanDonation): ByteArray? {
        val words = words()
        val message = if (donation.isVoice) words.voice else donation.text
        return voice.say(donation.name.ifEmpty { words.anonymous }, listOf(donation.aloud, message).filter { it.isNotEmpty() }.joinToString(": "))
    }
}
