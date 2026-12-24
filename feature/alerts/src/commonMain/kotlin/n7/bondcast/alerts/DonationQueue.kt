package n7.bondcast.alerts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import n7.bondcast.logging.Log
import n7.bondcast.memes.AirState
import n7.bondcast.memes.StageLine
import n7.bondcast.memes.StageSource
import n7.bondcast.memes.StageTurn
import n7.bondcast.memes.TurnEnd
import kotlin.time.TimeSource

/** Номера донатов: кто играет и кто ждёт. */
internal data class DonationQueueState(val playing: Long? = null, val waiting: List<Long> = emptyList())

/**
 * Очередь донатов: docs/donations.md. Это деньги зрителей, поэтому ни срока, ни предела у неё нет, а не сыгранное остаётся в
 * [list]. Зовут из потока [line].
 *
 * @param line общая очередь эфира: донаты в ней впереди мемов.
 */
internal class DonationQueue(
    private val line: StageLine,
    private val list: DonationList,
    private val show: (donation: CleanDonation, withCard: Boolean) -> DonationShow,
    private val volume: () -> Float,
    private val time: TimeSource,
) : StageSource {

    /** @param isAsked попросил стример: такой играет и вне эфира, для него самого. */
    private class Entry(val donation: CleanDonation, val isAsked: Boolean)

    private val current = MutableStateFlow(DonationQueueState())
    val state: StateFlow<DonationQueueState> = current.asStateFlow()

    private val waiting = ArrayList<Entry>()
    private var onStage: Turn? = null
    private var air = AirState.OFF

    /** Выключатель донатов. */
    private var isOn = true

    init {
        line.join(this, isFirst = true)
    }

    fun isBusy(id: Long): Boolean = onStage?.id == id || waiting.any { it.donation.id == id }

    /** Новый донат. Выключены — остаётся только в списке. */
    fun add(donation: CleanDonation) {
        if (!isOn) return Log.i(TAG, "донат ${donation.id}: донаты выключены, только в список")
        put(Entry(donation, isAsked = false))
    }

    /** Сыграть из списка, даже если донаты выключены: об этом попросил сам стример. */
    fun replay(donation: CleanDonation) {
        if (!isBusy(donation.id)) put(Entry(donation, isAsked = true))
    }

    private fun put(entry: Entry) {
        waiting += entry
        line.next()
    }

    fun air(state: AirState) {
        if (state == air) return
        val previous = air
        onStage?.count()
        air = state
        when {
            state == AirState.OFF -> hush()
            // оборвалась связь, а зритель почти ничего не увидел: сыграем заново, когда вернётся
            state == AirState.WAITING && previous != AirState.OFF -> onStage?.takeIf { !it.isDelivered }?.let {
                it.isAgain = true
                line.skip(this)
            }
        }
        line.next()
    }

    fun switch(on: Boolean) {
        if (on == isOn) return
        isOn = on
        if (on) return
        hush()
        line.next()
    }

    /** Оборвать только играющий донат. */
    fun skip() {
        onStage?.isAgain = false
        line.skip(this)
    }

    /** Замолчать; кто ждал, остаётся в списке непоказанным. */
    private fun hush() {
        line.stop(this)
        clear()
    }

    override fun clear() {
        onStage?.isAgain = false
        if (waiting.isNotEmpty()) Log.i(TAG, "не дождались эфира: ${waiting.size}")
        waiting.clear()
        publish()
    }

    override fun take(): StageTurn? {
        if (air == AirState.WAITING) return null
        val entry = waiting.firstOrNull { it.isAsked || air != AirState.OFF } ?: return null
        waiting -= entry
        return Turn(entry)
    }

    override fun moved() = publish()

    private fun publish() {
        current.value = DonationQueueState(onStage?.id, waiting.map { it.donation.id })
    }

    private inner class Turn(private val entry: Entry) : StageTurn {

        val id: Long get() = entry.donation.id
        private val withCard = air != AirState.NO_PICTURE
        private val isForViewers = air != AirState.OFF
        private val performance = show(entry.donation, withCard)
        override val durationMs: Long get() = performance.durationMs

        /** Сколько из этого зритель застал. */
        private var deliveredMs = 0L
        private var countedAt = time.markNow()

        /** Поставить обратно в начало очереди. */
        var isAgain = false

        /** Большую часть зритель застал: повторять из-за обрыва в конце незачем. */
        val isDelivered: Boolean get() = deliveredMs * 2 >= durationMs

        fun count() {
            val passed = countedAt.elapsedNow().inWholeMilliseconds
            countedAt = time.markNow()
            if (air == AirState.LIVE || air == AirState.NO_PICTURE && !withCard) deliveredMs += passed
        }

        override fun started() {
            onStage = this
            publish()
        }

        override suspend fun play() = performance.play(volume())

        override fun ended(end: TurnEnd) {
            count()
            val mark = when {
                isDelivered && performance.isCardUp -> DonationMark.SHOWN
                isForViewers && performance.isHeard && (isDelivered || end == TurnEnd.Done) -> DonationMark.HEARD
                else -> DonationMark.NOT_SHOWN
            }
            Log.i(TAG, "донат $id: $mark${if (end == TurnEnd.Done) "" else ", ${nameOf(end)}"}${if (isAgain) ", повторим" else ""}")
            list.mark(id, mark)
            // после «Стоп» на сцене может быть уже другой
            if (onStage === this) onStage = null
            if (isAgain && !isDelivered) waiting.add(0, entry)
            publish()
        }

        private fun nameOf(end: TurnEnd) = when (end) {
            TurnEnd.Done -> "до конца"
            TurnEnd.Stopped -> "оборван"
            TurnEnd.Hung -> "завис"
            is TurnEnd.Failed -> "не сыграл"
        }
    }

    private companion object {
        const val TAG = "Donations"
    }
}
