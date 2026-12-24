package n7.bondcast.rewards

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import n7.bondcast.memes.MemeFate
import n7.bondcast.memes.MemeOutcome
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Что приложение ещё должно сделать с заказом само. */
@Serializable
internal enum class Plan {
    NONE,

    /** Вернуть баллы. */
    REFUND,

    /** Вернуть, но сначала убедиться, что мем не сыграл другой телефон. */
    REFUND_CAREFULLY,

    /** Закрыть после эфира. */
    CLOSE,
}

/**
 * @param at когда зритель потратил баллы, по часам Twitch.
 * @param seenAt когда об этом узнали: пришло событие — часы телефона, нашли позже сами — то же, что [at].
 * @param managed наша ли награда; null — список наград ещё не пришёл.
 * @param isMeme к награде привязан мем. @param auto баллы вернуло само приложение.
 */
@Serializable
internal data class Order(
    val id: String,
    val channel: String,
    val rewardId: String,
    val title: String,
    val user: String,
    val cost: Int,
    val at: Long,
    val seenAt: Long,
    val managed: Boolean?,
    val isMeme: Boolean,
    val state: OrderState = OrderState.WAITING,
    val plan: Plan = Plan.NONE,
    val auto: Boolean = false,
) {
    val canRefund: Boolean get() = managed == true && state in REFUNDABLE

    private companion object {
        val REFUNDABLE = setOf(OrderState.WAITING, OrderState.PLAYED, OrderState.FAILED)
    }
}

/** @param device номер этой установки. Пропал журнал — пропал и номер: иначе панель считала бы сыгранное здесь известным нам. */
@Serializable
internal data class SavedJournal(
    val device: String,
    val orders: List<Order> = emptyList(),
    val bound: Set<String>? = null,
    val airEnd: Long? = null,
)

/**
 * Журнал заказов и правила, по которым за них возвращают баллы: docs/memes.md, «Заказы и возврат». Ни сети, ни диска здесь
 * нет. Зовут из одного потока.
 */
internal class OrderJournal(private val now: () -> Long) {

    private val all = LinkedHashMap<String, Order>()

    /** Отданы мемам в этом запуске: их судьбу мемы ещё сообщат. */
    private val given = HashSet<String>()

    /** Сыграны другими телефонами. */
    private var elsewhere = emptySet<String>()

    /** Когда панель последний раз сказала, что сыграли другие. */
    private var heardAt: Long? = null

    /** Награды с мемом; null — панель ещё ни разу не отвечала. */
    var bound: Set<String>? = null
        private set

    private var device = ""
    private var airSince: Long? = null

    /** Конец последнего эфира; null — он идёт. */
    private var airEnd: Long? = null

    private val changes = MutableStateFlow(0)

    /** Растёт с каждым изменением. */
    val version: StateFlow<Int> = changes.asStateFlow()

    operator fun get(id: String): Order? = all[id]

    fun load(saved: SavedJournal) {
        device = saved.device
        saved.orders.forEach { all[it.id] = it }
        bound = saved.bound
        // эфир оборвался вместе с приложением: когда он кончился, неизвестно, поэтому час считаем с этой минуты
        airEnd = saved.airEnd ?: now()
        changed()
    }

    fun saved() = SavedJournal(device, all.values.toList(), bound, airEnd)

    fun last(count: Int, channel: String?, onlyMemes: Boolean = false): List<Order> =
        all.values.filter { it.channel == channel && (it.isMeme || !onlyMemes) }.sortedByDescending { it.at }.take(count)

    val isOnAir: Boolean get() = airSince != null

    fun air(on: Boolean) {
        if (on == isOnAir) return
        airSince = if (on) now() else null
        airEnd = if (on) null else now()
        changed()
    }

    /** Записать заказ. true — его надо играть. */
    fun take(order: Order): Boolean {
        val known = all[order.id]
        if (known != null && (known.state != OrderState.WAITING || known.plan != Plan.NONE || known.id in given)) return false
        if (order.id in elsewhere) {
            put(order.copy(state = OrderState.PLAYED, isMeme = true))
            return false
        }
        given += order.id
        if (known == null) put(order)
        return true
    }

    /** Судьбу этого заказа ещё сообщат мемы. */
    fun isGiven(id: String): Boolean = id in given

    fun told(outcome: MemeOutcome) {
        val known = all[outcome.orderId] ?: return
        val order = known.copy(isMeme = known.isMeme || outcome.fate !in setOf(MemeFate.NO_MEME, MemeFate.STOPPED))
        // начавшийся мем уже записан сыгранным, но мог и сломаться, ничего не показав, или связь не вернулась к сообщению зрителя
        val isLost = order.state == OrderState.PLAYED && (outcome.fate == MemeFate.FAILED || outcome.fate == MemeFate.NO_AIR)
        if (order.state != OrderState.WAITING && !isLost) return
        when (outcome.fate) {
            MemeFate.STARTED, MemeFate.PLAYED -> put(order.copy(state = OrderState.PLAYED, plan = Plan.CLOSE))
            MemeFate.STOPPED -> if (order.isMeme) put(order.copy(state = OrderState.FAILED, plan = Plan.NONE)) else notMeme(order)
            MemeFate.NO_MEME -> if (order.isMeme) fail(order) else notMeme(order)
            MemeFate.NO_AIR, MemeFate.TOO_OLD, MemeFate.QUEUE_FULL, MemeFate.FAILED -> fail(order)
        }
    }

    /** Мема у награды нет: чужую забываем, а заказ нашей ждёт самого стримера. */
    private fun notMeme(order: Order) {
        if (order.managed == false) remove(order)
    }

    /** Незакрытый заказ, который здесь не играл и играть уже поздно. */
    fun late(order: Order) = fail((all[order.id] ?: order).copy(isMeme = true))

    /** Заказ, о котором узнали только от Twitch. Играть его здесь никто не будет. */
    fun adopt(order: Order) {
        if (order.id in all) return
        put(if (order.id in elsewhere) order.copy(state = OrderState.PLAYED, isMeme = true) else order)
    }

    private fun fail(order: Order) = put(
        when {
            order.managed == false -> order.copy(state = OrderState.FAILED, plan = Plan.NONE)
            airSince.let { it != null && order.seenAt >= it } -> order.copy(state = OrderState.FAILED, plan = Plan.REFUND)
            // заказ пришёл не в наш эфир: пока панель не ответит, он мог сыграть и на другом телефоне
            else -> order.copy(state = OrderState.WAITING, plan = Plan.REFUND_CAREFULLY)
        },
    )

    /** Пришёл список наград: теперь видно, какие из них наши. */
    fun known(rewards: Map<String, Boolean>) {
        all.values.toList().forEach { order ->
            val managed = rewards[order.rewardId] ?: return@forEach
            if (managed == order.managed) return@forEach
            val fresh = order.copy(managed = managed)
            when {
                managed || order.state != OrderState.WAITING -> put(fresh)
                !order.isMeme && order.id !in given -> remove(order)
                order.plan == Plan.REFUND_CAREFULLY -> fail(fresh)
                else -> put(fresh)
            }
        }
    }

    fun bind(rewards: Set<String>) {
        if (rewards == bound) return
        bound = rewards
        changed()
    }

    /** Панель назвала заказы, сыгранные другими телефонами. */
    fun heard(played: Set<String>) {
        heardAt = now()
        elsewhere = played
        played.mapNotNull(all::get).forEach { order ->
            val isOpen = order.state == OrderState.FAILED || order.state == OrderState.WAITING && order.plan == Plan.REFUND_CAREFULLY
            // закроет его тот, кто сыграл: у него и час после эфира свой
            if (isOpen) put(order.copy(state = OrderState.PLAYED, plan = Plan.NONE, isMeme = true))
        }
    }

    /** За кого пора вернуть баллы. Начатый возврат доводим до конца всегда, новый — только пока мемы включены. */
    fun refundable(channel: String, memesOn: Boolean): List<String> = all.values
        .filter { it.channel == channel && (it.state == OrderState.REFUNDING || memesOn && isDue(it)) }
        .map { it.id }

    private fun isDue(order: Order): Boolean {
        if (order.managed != true || order.rewardId !in bound.orEmpty() || order.id in elsewhere) return false
        return when (order.plan) {
            Plan.REFUND -> order.state == OrderState.FAILED
            Plan.REFUND_CAREFULLY -> order.state == OrderState.WAITING && heardAt.let { it != null && it >= order.seenAt + CAREFUL_MS }
            Plan.NONE, Plan.CLOSE -> false
        }
    }

    /** С этой минуты заказ не играет. @param auto решило само приложение. */
    fun startRefund(id: String, auto: Boolean) {
        val order = all[id] ?: return
        if (order.canRefund) put(order.copy(state = OrderState.REFUNDING, plan = Plan.NONE, auto = auto))
    }

    fun finished(id: String, state: OrderState) {
        all[id]?.let { put(it.copy(state = state, plan = Plan.NONE, auto = it.auto && state == OrderState.REFUNDED)) }
    }

    /** Twitch сказал, что награда не наша: вернуть баллы отсюда нельзя. */
    fun notOurs(id: String) {
        all[id]?.let { put(it.copy(managed = false, state = OrderState.FAILED, plan = Plan.NONE, auto = false)) }
    }

    /** Сыгранные, которые пора закрыть: час после эфира вышел. */
    fun closable(channel: String): List<Order> {
        val end = airEnd ?: return emptyList()
        return if (now() < end + CLOSE_AFTER_MS) emptyList() else all.values.filter { it.channel == channel && it.isToClose }
    }

    /** Через сколько появится, что закрывать; null — нечего или идёт эфир. */
    fun closeIn(channel: String): Long? {
        val end = airEnd ?: return null
        return if (all.values.any { it.channel == channel && it.isToClose }) (end + CLOSE_AFTER_MS - now()).coerceAtLeast(0) else null
    }

    private val Order.isToClose get() = managed == true && state == OrderState.PLAYED && plan == Plan.CLOSE

    private fun put(order: Order) {
        if (all[order.id] == order) return
        all[order.id] = order
        forget()
        changed()
    }

    private fun remove(order: Order) {
        all.remove(order.id)
        changed()
    }

    /** Незаконченные держим и сверх предела: о забытом сыгранном заказе приложение решило бы, что он не сыграл. */
    private fun forget() {
        if (all.size <= KEEP) return
        val oldest = all.values.firstOrNull { it.state == OrderState.REFUNDED || it.state == OrderState.CLOSED }
            ?: if (all.size > KEEP_UNFINISHED) all.values.first() else return
        all.remove(oldest.id)
    }

    private fun changed() {
        changes.value++
    }

    companion object {
        const val KEEP = 500
        const val KEEP_UNFINISHED = 3_000

        /** Другой телефон играет заказ не сразу: до двух минут очереди, минута без связи и сам мем. */
        val CAREFUL_MS = 4.minutes.inWholeMilliseconds
        val CLOSE_AFTER_MS = 1.hours.inWholeMilliseconds
    }
}
