package n7.bondcast.alerts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import n7.bondcast.donations.Donation

/** Что зритель уже получил за свой донат. Порядок важен: повтор может только прибавить. */
@Serializable
internal enum class DonationMark { NOT_SHOWN, HEARD, SHOWN }

/**
 * Донат на диске — каким пришёл: правила очистки ещё поменяются. Играет он или ждёт, сюда не пишем: оборвалось приложение —
 * значит, не показан.
 *
 * @param at когда пришёл, по часам телефона.
 */
@Serializable
internal data class SavedDonation(
    val id: Long,
    val name: String,
    val text: String,
    val amount: Double,
    val currency: String,
    val isVoice: Boolean,
    val at: Long,
    val mark: DonationMark = DonationMark.NOT_SHOWN,
)

/**
 * Донат, каким его можно показать в эфире. Без суммы — это сообщение за баллы канала ([ViewerMessagesImpl]).
 *
 * @param name пусто — зритель не назвался. @param aloud сумма словами, для голоса.
 */
internal data class CleanDonation(
    val id: Long,
    val name: String,
    val amount: String,
    val aloud: String,
    val text: String,
    val isVoice: Boolean,
)

internal class KeptDonation private constructor(val saved: SavedDonation, val clean: CleanDonation) {

    constructor(saved: SavedDonation) : this(
        saved,
        CleanDonation(
            id = saved.id,
            name = cleanText(saved.name, NAME_LIMIT),
            amount = amountText(saved.amount, saved.currency),
            aloud = amountAloud(saved.amount, saved.currency),
            text = cleanText(saved.text, MESSAGE_LIMIT),
            isVoice = saved.isVoice,
        ),
    )

    fun marked(mark: DonationMark) = KeptDonation(saved.copy(mark = mark), clean)
}

/** Последние донаты. Ни диска, ни очереди здесь нет. Зовут из одного потока. */
internal class DonationList(private val now: () -> Long) {

    private val all = LinkedHashMap<Long, KeptDonation>()
    private val changes = MutableStateFlow(0)

    /** Растёт с каждым изменением. */
    val version: StateFlow<Int> = changes.asStateFlow()

    operator fun get(id: Long): KeptDonation? = all[id]

    fun load(saved: List<KeptDonation>) {
        saved.forEach { all[it.saved.id] = it }
        changes.value++
    }

    /** @param isBusy донат ещё ждёт или играет: такой не забываем и сверх предела. @return null — этот донат уже был. */
    fun add(donation: Donation, isBusy: (Long) -> Boolean): KeptDonation? {
        if (donation.id in all) return null
        val kept = KeptDonation(
            SavedDonation(
                id = donation.id,
                name = donation.userName,
                text = donation.text,
                amount = donation.amount,
                currency = donation.currency,
                isVoice = donation.voiceUrl != null,
                at = now(),
            ),
        )
        all[donation.id] = kept
        forget { it == donation.id || isBusy(it) }
        changes.value++
        return kept
    }

    fun mark(id: Long, mark: DonationMark) {
        val kept = all[id] ?: return
        if (mark <= kept.saved.mark) return
        all[id] = kept.marked(mark)
        changes.value++
    }

    /** Отметка была ошибкой: зритель этого не застал. @param to какой она была до показа. */
    fun unmark(id: Long, to: DonationMark) {
        val kept = all[id] ?: return
        if (to >= kept.saved.mark) return
        all[id] = kept.marked(to)
        changes.value++
    }

    fun saved(): List<SavedDonation> = all.values.map { it.saved }

    /** Новые первыми. */
    fun recent(): List<KeptDonation> = all.values.reversed()

    private fun forget(isBusy: (Long) -> Boolean) {
        val extra = all.size - KEEP
        if (extra > 0) all.keys.filterNot(isBusy).take(extra).forEach(all::remove)
    }

    companion object {
        const val KEEP = 100
    }
}
