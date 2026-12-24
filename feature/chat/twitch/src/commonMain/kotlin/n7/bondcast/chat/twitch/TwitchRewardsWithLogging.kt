package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log

internal class TwitchRewardsWithLogging(
    private val origin: TwitchRewards,
) : TwitchRewards {

    private val logScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        logScope.launch { origin.access.collect { Log.i(TAG, "доступ → $it") } }
        logScope.launch { origin.rewards.collect { Log.i(TAG, "наград: ${it?.size ?: "неизвестно"}") } }
        logScope.launch { origin.orders.collect { Log.i(TAG, "заказ «${it.rewardTitle}» шёл ${it.receivedAtMs - it.sentAtMs} мс") } }
    }

    override val access: StateFlow<RewardsAccess> get() = origin.access
    override val channel: StateFlow<TwitchChannel?> get() = origin.channel
    override val connections: StateFlow<Int> get() = origin.connections
    override val rewards: StateFlow<List<TwitchReward>?> get() = origin.rewards
    override val orders: SharedFlow<TwitchRewardOrder> get() = origin.orders

    override fun start() {
        Log.i(TAG, "старт")
        origin.start()
    }

    override fun refresh() = origin.refresh()

    override suspend fun reload(): TwitchReply<List<TwitchReward>> = origin.reload()

    override suspend fun create(fields: RewardFields): TwitchReply<TwitchReward> =
        origin.create(fields).also { Log.i(TAG, "создать «${fields.title}»: ${it.said()}") }

    override suspend fun change(rewardId: String, fields: RewardFields): TwitchReply<TwitchReward> =
        origin.change(rewardId, fields).also { Log.i(TAG, "изменить $rewardId: ${it.said()}") }

    override suspend fun delete(rewardId: String): TwitchReply<Unit> =
        origin.delete(rewardId).also { Log.i(TAG, "удалить $rewardId: ${it.said()}") }

    override suspend fun openOrders(rewardId: String): TwitchReply<List<TwitchRedemption>> =
        origin.openOrders(rewardId).also { reply ->
            Log.i(TAG, "незакрытые заказы $rewardId: ${(reply as? TwitchReply.Done)?.value?.size ?: reply.said()}")
        }

    override suspend fun redemptions(rewardId: String, orderIds: List<String>): TwitchReply<List<TwitchRedemption>> =
        origin.redemptions(rewardId, orderIds)

    override suspend fun finish(rewardId: String, orderIds: List<String>, refund: Boolean): TwitchReply<Set<String>> =
        origin.finish(rewardId, orderIds, refund).also { reply ->
            val done = (reply as? TwitchReply.Done)?.value?.size
            Log.i(TAG, "${if (refund) "вернуть баллы" else "закрыть заказы"}: ${done?.let { "$it из ${orderIds.size}" } ?: reply.said()}")
        }

    private fun TwitchReply<*>.said(): String = when (this) {
        is TwitchReply.Done -> "готово"
        is TwitchReply.Refused -> "отказ $why"
        is TwitchReply.Failed -> "сбой, $cause"
    }

    private companion object {
        const val TAG = "TwitchRewards"
    }
}
