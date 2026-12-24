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

/** Номера донатов: кто играет и кто ждёт очереди. Ждущих начала эфира в [waiting] нет. */
internal data class DonationQueueState(val playing: Long? = null, val waiting: List<Long> = emptyList())

/**
 * Очередь донатов: docs/donations.md. Это деньги зрителей, поэтому ни срока, ни предела у неё нет, а не сыгранное остаётся в
 * [list]. Зовут из потока [line].
 *
 * Обрыв видно не сразу: ещё секунд пять — пятнадцать эфир числится живым. Поэтому помним, когда кого показывали, и узнав об обрыве,
 * вычитаем время, которого зритель не застал, — и у тех, кто уже доиграл.
 *
 * @param line общая очередь эфира: донаты в ней впереди мемов. @param speeches голос готовим заранее: тому, кто играет, и следующему.
 */
internal class DonationQueue(
    private val line: StageLine,
    private val list: DonationList,
    private val show: (donation: CleanDonation, withCard: Boolean) -> DonationShow,
    private val speeches: DonationSpeeches,
    private val volume: () -> Float,
    private val time: TimeSource,
) : StageSource {

    /**
     * @param isAsked играет и вне эфира, для самого стримера. @param isOwed пришёл сам, и зритель должен его увидеть: после показа
     * вне эфира ждёт эфира. @param number каким по счёту встал.
     */
    private class Entry(val donation: CleanDonation, var isAsked: Boolean, val isOwed: Boolean, val number: Int)

    private val current = MutableStateFlow(DonationQueueState())
    val state: StateFlow<DonationQueueState> = current.asStateFlow()

    private val waiting = ArrayList<Entry>()
    private var onStage: Turn? = null

    /** Закончили недавно, и обрыв ещё может отнять у них зрителя. */
    private val justEnded = ArrayList<Turn>()
    private var count = 0
    private val start = time.markNow()
    private val nowMs get() = start.elapsedNow().inWholeMilliseconds
    private val air get() = line.air

    /** Выключатель донатов. */
    private var isOn = true

    init {
        line.join(this, isFirst = true)
    }

    fun isBusy(id: Long): Boolean = onStage?.id == id || waiting.any { it.donation.id == id }

    /** Новый донат. Выключены — остаётся только в списке. @param isStreamerHere стример смотрит в приложение: сыграть ему и без эфира. */
    fun add(donation: CleanDonation, isStreamerHere: Boolean) {
        if (!isOn) return Log.i(TAG, "донат ${donation.id}: донаты выключены, только в список")
        put(donation, isAsked = isStreamerHere && air == AirState.OFF, isOwed = true)
    }

    /** Сыграть из списка, даже если донаты выключены: об этом попросил сам стример. */
    fun replay(donation: CleanDonation) {
        if (!isBusy(donation.id)) return put(donation, isAsked = true, isOwed = false)
        waiting.firstOrNull { it.donation.id == donation.id }?.isAsked = true
        line.next()
    }

    private fun put(donation: CleanDonation, isAsked: Boolean, isOwed: Boolean) {
        waiting += Entry(donation, isAsked, isOwed, count++)
        line.next()
    }

    /** На своё прежнее место: перед теми, кто встал позже. */
    private fun putBack(entry: Entry) {
        val later = waiting.indexOfFirst { it.number > entry.number }
        waiting.add(if (later < 0) waiting.size else later, entry)
    }

    override fun airChanged(previous: AirState, unseenMs: Long) {
        onStage?.count(previous)
        when (air) {
            AirState.OFF -> hush()
            AirState.WAITING -> lost(nowMs - unseenMs)
            AirState.LIVE, AirState.NO_PICTURE -> Unit
        }
    }

    /** Оборвалась связь: кого зритель почти не увидел, сыграем заново, когда она вернётся. @param sinceMs с этой минуты он не видел ничего. */
    private fun lost(sinceMs: Long) {
        justEnded.filter { it.unsee(sinceMs) && !it.isDelivered }.forEach { turn ->
            justEnded -= turn
            turn.takeBack()
        }
        onStage?.let { turn ->
            val wasOnAir = turn.isForViewers || turn.isSeen
            turn.unsee(sinceMs)
            if (wasOnAir && !turn.isDelivered && !turn.isDropped) {
                turn.isAgain = true
                line.skip(this)
            }
        }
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
        onStage?.isDropped = true
        line.skip(this)
    }

    /** Замолчать; кто ждал, остаётся в списке непоказанным. */
    private fun hush() {
        line.stop(this)
        clear()
    }

    override fun clear() {
        onStage?.isDropped = true
        justEnded.forEach { it.isDropped = true }
        if (waiting.isNotEmpty()) Log.i(TAG, "не дождались эфира: ${waiting.size}")
        waiting.clear()
        publish()
    }

    override fun take(): StageTurn? {
        val entry = playable() ?: return null
        waiting -= entry
        // вернётся в очередь — уже ради зрителя
        entry.isAsked = false
        return Turn(entry)
    }

    /** Кого можно играть при таком эфире. */
    private fun playable(): Entry? = if (air == AirState.WAITING) null else waiting.firstOrNull(::isInLine)

    /** Эфира нет — ждать очереди нечего, если только не просили. */
    private fun isInLine(entry: Entry) = entry.isAsked || air != AirState.OFF

    override fun moved() = publish()

    private fun publish() {
        current.value = DonationQueueState(onStage?.id, waiting.filter(::isInLine).map { it.donation.id })
        val next = playable()
        // пока связи нет, следующему не готовим: компьютер не ответит, и донат достался бы голосу телефона
        speeches.keep(setOfNotNull(onStage?.id, (next ?: waiting.firstOrNull())?.donation?.id))
        next?.let { speeches.of(it.donation) }
    }

    private inner class Turn(private val entry: Entry) : StageTurn {

        val id: Long get() = entry.donation.id
        private val withCard = air != AirState.NO_PICTURE
        val isForViewers = air != AirState.OFF
        private val performance = show(entry.donation, withCard)
        override val durationMs: Long get() = performance.durationMs

        private val markBefore = list[id]?.saved?.mark ?: DonationMark.NOT_SHOWN

        /** Когда его застал зритель, по часам очереди. */
        private var seen = emptyList<LongRange>()
        private var countedAt = nowMs

        /** Сыграть ещё раз. */
        var isAgain = false

        /** Стример его оборвал: сам он уже не вернётся. */
        var isDropped = false

        val isSeen: Boolean get() = seen.isNotEmpty()

        /** Большую часть зритель застал: повторять из-за обрыва в конце незачем. */
        val isDelivered: Boolean get() = seen.sumOf { it.last - it.first } * 2 >= durationMs

        /** @param air каким был эфир с прошлого подсчёта. */
        fun count(air: AirState) {
            val from = countedAt
            countedAt = nowMs
            if (countedAt > from && (air == AirState.LIVE || air == AirState.NO_PICTURE && !withCard)) seen = seen + listOf(from..countedAt)
        }

        /** С [sinceMs] зритель не видел ничего. @return false — и не должен был. */
        fun unsee(sinceMs: Long): Boolean {
            if (seen.none { it.last > sinceMs }) return false
            seen = seen.filter { it.first < sinceMs }.map { it.first..minOf(it.last, sinceMs) }
            return true
        }

        /** Уже доиграл, а зритель его не застал. */
        fun takeBack() {
            val isBack = !isDropped && !isBusy(id)
            Log.i(TAG, "донат $id: зритель его не застал${if (isBack) ", повторим" else ""}")
            list.unmark(id, markBefore)
            if (isBack) putBack(entry)
        }

        override fun started() {
            onStage = this
            publish()
        }

        override suspend fun play() = performance.play(volume())

        override fun ended(end: TurnEnd) {
            count(air)
            val isBack = (isAgain || entry.isOwed && !isForViewers) && !isDelivered && !isDropped
            val mark = when {
                isDelivered && performance.isCardUp -> DonationMark.SHOWN
                isForViewers && performance.isHeard && (isDelivered || end == TurnEnd.Done) -> DonationMark.HEARD
                else -> DonationMark.NOT_SHOWN
            }
            Log.i(TAG, "донат $id: $mark${if (end == TurnEnd.Done) "" else ", ${nameOf(end)}"}${if (isBack) ", повторим" else ""}")
            list.mark(id, mark)
            // после «Стоп» на сцене может быть уже другой
            if (onStage === this) onStage = null
            if (isBack) putBack(entry)
            justEnded.removeAll { !it.isSeen || it.seen.last().last < nowMs - LATE_NEWS_MS }
            if (isSeen && !isBack) justEnded += this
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

        /** Позже об обрыве уже не узнают: сторож ждёт подтверждений не дольше семнадцати секунд, см. AckWatchdog. */
        const val LATE_NEWS_MS = 30_000L
    }
}
