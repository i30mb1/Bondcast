package n7.bondcast.rewards

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import n7.bondcast.chat.twitch.RedemptionStatus
import n7.bondcast.chat.twitch.RewardRefusal
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchRedemption
import n7.bondcast.chat.twitch.TwitchReply
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.logging.Log
import n7.bondcast.memes.MemeController
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Меняет заказы на Twitch: возвращает баллы, закрывает сыгранное и находит пропущенное. Возврат сначала записан на диск и
 * только потом отправлен: убей систему приложение посередине, при запуске он продолжится, а мем не сыграет.
 *
 * @param play отдать мемам заказ и то, что зритель к нему написал.
 */
internal class Payback(
    private val journal: OrderJournal,
    private val files: DeskFiles,
    private val twitch: TwitchRewards,
    private val memes: MemeController,
    private val now: () -> Long,
    private val play: (Order, text: String) -> Unit,
) {
    /** Команда панели и само приложение не должны взяться за один заказ разом. */
    private val turn = Mutex()

    /** Вернуть баллы всем, кому пора. false — сбой, повторить позже. */
    suspend fun refundDue(memesOn: Boolean): Boolean = turn.withLock {
        val channel = twitch.channel.value ?: return true
        val ids = journal.refundable(channel.id, memesOn)
        ids.forEach { journal.startRefund(it, auto = true) }
        finish(ids, refund = true)
    }

    /** Закрыть сыгранное, если после эфира прошёл час. false — сбой. */
    suspend fun closeDue(): Boolean {
        while (true) {
            val channel = twitch.channel.value ?: return true
            val due = journal.closable(channel.id)
            if (due.isEmpty()) return true
            val batch = due.filter { it.rewardId == due.first().rewardId }.take(CLOSE_BATCH).map { it.id }
            if (!turn.withLock { finish(batch, refund = false) }) return false
            delay(CLOSE_PAUSE)
        }
    }

    /** Так решил стример. Ответ на каждый заказ — код отказа из docs/memes.md или null, если баллы вернулись. */
    suspend fun refund(ids: List<String>): List<String?> {
        if (twitch.access.value != TwitchAccess.READY) return ids.map { "login" }
        val refused = ids.associateWith { id ->
            val order = journal[id]?.takeIf { it.channel == twitch.channel.value?.id }
            when {
                order == null -> "gone"
                order.managed != true -> "not_ours"
                order.state == OrderState.CLOSED -> "closed"
                else -> null
            }
        }
        val mine = ids.filter { refused[it] == null && journal[it]?.state != OrderState.REFUNDED }
        // сразу, ещё до очереди: с этой секунды мем играть не должен
        mine.forEach { journal.startRefund(it, auto = false) }
        mine.filter(journal::isGiven).forEach { memes.withdraw(it) }
        turn.withLock { finish(mine, refund = true) }
        return ids.map { id ->
            refused[id] ?: when (journal[id]?.state) {
                OrderState.REFUNDED -> null
                OrderState.CLOSED -> "closed"
                OrderState.FAILED -> "not_ours"
                // возврат начат, и приложение будет повторять его само
                else -> "twitch"
            }
        }
    }

    /** Разобрать все незакрытые заказы награды перед удалением. Код отказа или null — не осталось ни одного. */
    suspend fun empty(reward: TwitchReward): String? {
        repeat(ROUNDS) {
            // список у Twitch обновляется не мгновенно: заказ, сделанный перед самым удалением, виден в нём не сразу
            delay(ROUND_PAUSE)
            val open = when (val reply = twitch.openOrders(reward.id)) {
                is TwitchReply.Done -> reply.value
                is TwitchReply.Refused -> return reply.why.code
                is TwitchReply.Failed -> return "twitch"
            }
            if (open.isEmpty()) return null
            val channel = twitch.channel.value?.id ?: return "login"
            open.forEach { journal.adopt(it.toOrder(reward, channel)) }
            val (played, rest) = open.map { it.id }.partition { isPlayed(it) }
            rest.forEach { journal.startRefund(it, auto = false) }
            val isDone = turn.withLock { finish(rest, refund = true) && finish(played, refund = false) }
            if (!isDone) return if (twitch.access.value == TwitchAccess.READY) "twitch" else "login"
        }
        return "twitch"
    }

    /** Ждущий мем снимаем с очереди, иначе он сыграл бы уже после возврата. */
    private suspend fun isPlayed(id: String): Boolean {
        val order = journal[id] ?: return false
        val mayStart = order.state == OrderState.WAITING && journal.isGiven(id)
        return order.state == OrderState.PLAYED || mayStart && !memes.withdraw(id)
    }

    /**
     * Заказы, о которых событие не пришло: телефон был без связи или выключен. Свежие — играть, остальным — вернуть баллы.
     * Только у наших наград с мемом. false — сбой.
     */
    suspend fun findMissed(): Boolean {
        val channel = twitch.channel.value?.id ?: return true
        val ours = twitch.rewards.value.orEmpty().filter { it.managed && it.id in journal.bound.orEmpty() }
        var isFine = true
        for (reward in ours) {
            val waited = journal.last(Int.MAX_VALUE, channel).filter { it.rewardId == reward.id && it.isForgotten }.map { it.id }
            when (val reply = twitch.openOrders(reward.id)) {
                is TwitchReply.Done -> {
                    if (twitch.channel.value?.id != channel) return true
                    reply.value.forEach { missed(it.toOrder(reward, channel), it.text) }
                    // ждали мема, а у Twitch уже закрыты: кто-то решил это без нас
                    val gone = waited - reply.value.mapTo(HashSet()) { it.id }
                    if (gone.isNotEmpty()) isFine = askStatus(reward.id, gone) && isFine
                }
                is TwitchReply.Refused -> if (reply.why == RewardRefusal.LOGIN) return false
                is TwitchReply.Failed -> isFine = false
            }
        }
        return isFine
    }

    /** Ждёт с прошлого запуска: мемы о нём уже не помнят. */
    private val Order.isForgotten get() = state == OrderState.WAITING && plan == Plan.NONE && !journal.isGiven(id)

    private fun missed(order: Order, text: String) {
        val known = journal[order.id]
        // пришёл, когда мема у награды не было: его ждёт сам стример
        if (known != null && !(known.isForgotten && known.isMeme)) return
        Log.i(TAG, "«${order.title}»: заказ пропустили, ему ${(now() - order.at) / 1000} с")
        if (now() - order.at <= FRESH_MS) play(known ?: order, text) else journal.late(order)
    }

    private fun TwitchRedemption.toOrder(reward: TwitchReward, channel: String) = Order(
        id = id,
        channel = channel,
        rewardId = reward.id,
        title = reward.title,
        user = userName,
        cost = cost,
        at = redeemedAtMs,
        seenAt = redeemedAtMs,
        managed = true,
        isMeme = reward.id in journal.bound.orEmpty(),
    )

    /** Звать под [turn]. Возвраты к этому времени уже отмечены в журнале. */
    private suspend fun finish(ids: List<String>, refund: Boolean): Boolean {
        if (ids.isEmpty()) return true
        if (!files.save(journal)) return false
        var isFine = true
        // пока писали на диск, стример мог попросить баллы назад: такой заказ закрывать уже нельзя
        val expected = if (refund) OrderState.REFUNDING else OrderState.PLAYED
        ids.mapNotNull(journal::get).groupBy({ it.rewardId }, { it.id }).forEach { (rewardId, all) ->
            all.chunked(if (refund) REFUND_BATCH else CLOSE_BATCH).forEach { batch ->
                val ready = batch.filter { journal[it]?.state == expected }
                if (ready.isNotEmpty()) isFine = send(rewardId, ready, refund) && isFine
            }
        }
        files.save(journal)
        return isFine
    }

    private suspend fun send(rewardId: String, ids: List<String>, refund: Boolean): Boolean {
        val channel = twitch.channel.value
        return when (val reply = twitch.finish(rewardId, ids, refund)) {
            is TwitchReply.Done -> {
                // вошли в другой аккаунт — ответ не про эти заказы
                if (twitch.channel.value?.id != channel?.id) return false
                reply.value.forEach { journal.finished(it, if (refund) OrderState.REFUNDED else OrderState.CLOSED) }
                val rest = ids - reply.value
                rest.isEmpty() || askStatus(rewardId, rest)
            }
            is TwitchReply.Refused -> {
                if (reply.why == RewardRefusal.NOT_OURS) ids.forEach(journal::notOurs)
                reply.why == RewardRefusal.NOT_OURS
            }
            is TwitchReply.Failed -> false
        }
    }

    /** Эти заказы уже не открыты: узнать у Twitch, чем они кончились. */
    private suspend fun askStatus(rewardId: String, ids: List<String>): Boolean {
        val channel = twitch.channel.value?.id
        return ids.chunked(REFUND_BATCH).all { batch ->
            val reply = twitch.redemptions(rewardId, batch)
            if (reply !is TwitchReply.Done || twitch.channel.value?.id != channel) return false
            val found = reply.value.associate { it.id to it.status }
            batch.forEach { id ->
                when (found[id]) {
                    RedemptionStatus.REFUNDED -> journal.finished(id, OrderState.REFUNDED)
                    RedemptionStatus.OPEN -> Unit
                    // пропал вместе с наградой: удаляя её, Twitch закрывает заказы
                    RedemptionStatus.CLOSED, null -> journal.finished(id, OrderState.CLOSED)
                }
            }
            RedemptionStatus.OPEN !in found.values
        }
    }

    private companion object {
        const val TAG = "Rewards"
        const val REFUND_BATCH = 50
        const val CLOSE_BATCH = 10
        val CLOSE_PAUSE = 1.seconds
        const val ROUNDS = 5
        val ROUND_PAUSE = 1.seconds
        val FRESH_MS = 2.minutes.inWholeMilliseconds
    }
}

/** Коды отказов для панели: docs/memes.md, «Команды». */
internal val RewardRefusal.code: String
    get() = when (this) {
        RewardRefusal.LOGIN -> "login"
        RewardRefusal.NOT_OURS -> "not_ours"
        RewardRefusal.GONE -> "gone"
        RewardRefusal.TITLE_TAKEN -> "title_taken"
        RewardRefusal.NO_ROOM -> "no_room"
        RewardRefusal.REJECTED -> "rejected"
        RewardRefusal.NO_POINTS -> "twitch"
        RewardRefusal.BAD -> "bad"
    }
