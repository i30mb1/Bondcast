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
    override val rewards: StateFlow<List<TwitchReward>?> get() = origin.rewards
    override val orders: SharedFlow<TwitchRewardOrder> get() = origin.orders

    override fun start() {
        Log.i(TAG, "старт")
        origin.start()
    }

    override fun refresh() = origin.refresh()

    private companion object {
        const val TAG = "TwitchRewards"
    }
}
