package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.logging.Log
import kotlin.math.min
import kotlin.time.Clock

internal class TwitchRewardsImpl(
    private val session: TwitchSession,
    private val connection: EventSubConnection,
    private val api: TwitchApi,
) : TwitchRewards {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = MutableStateFlow(false)
    private val asked = MutableStateFlow(0)

    override val access: StateFlow<RewardsAccess> =
        session.authState.map { it.rewardsAccess }.stateIn(scope, SharingStarted.Eagerly, session.authState.value.rewardsAccess)

    private val _rewards = MutableStateFlow<List<TwitchReward>?>(null)
    override val rewards: StateFlow<List<TwitchReward>?> = _rewards.asStateFlow()

    private val _orders = MutableSharedFlow<TwitchRewardOrder>(extraBufferCapacity = 64)
    override val orders: SharedFlow<TwitchRewardOrder> = _orders.asSharedFlow()

    override fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        // слушаем раньше, чем подписываемся: первый заказ приходит сразу
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.notifications.collect(::onNotification) }
        connection.start()
        scope.launch { follow() }
    }

    override fun refresh() {
        asked.update { it + 1 }
    }

    private val TwitchAuthState.rewardsAccess: RewardsAccess
        get() = when {
            this !is TwitchAuthState.LoggedIn -> RewardsAccess.LOGGED_OUT
            TwitchConfig.SCOPE_REDEMPTIONS in scopes -> RewardsAccess.READY
            else -> RewardsAccess.NEEDS_LOGIN
        }

    private suspend fun follow() {
        session.authState
            .map { session.userId.takeIf { _ -> it.rewardsAccess == RewardsAccess.READY } }
            .distinctUntilChanged()
            .collectLatest { userId ->
                _rewards.value = null
                if (userId == null) return@collectLatest
                connection.register(EventSubSubscription(REDEMPTION, "1", buildJsonObject { put("broadcaster_user_id", userId) }, userId))
                asked.collectLatest { load(userId) }
            }
    }

    private suspend fun load(userId: String) {
        var failures = 0
        while (true) {
            try {
                val token = session.accessToken() ?: throw IOException("токен Twitch не обновился")
                // null прежний список не стирает: сбой это или отказ, награды от него не исчезли
                api.getRewards(token, userId)?.let { _rewards.value = it } ?: Log.w(TAG, "у канала нет баллов")
                return
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "награды не узнали: $e")
            }
            delay(min(MAX_DELAY_MS, FIRST_DELAY_MS shl min(failures++, SHIFT_CAP)))
        }
    }

    private fun onNotification(note: EventSubNotification) {
        if (note.type != REDEMPTION) return
        val receivedAtMs = Clock.System.now().toEpochMilliseconds()
        runCatching { order(note, receivedAtMs) }
            .onSuccess { _orders.tryEmit(it) }
            .onFailure { Log.w(TAG, "не разобрали заказ из сообщения ${note.messageId}: $it") }
    }

    private fun order(note: EventSubNotification, receivedAtMs: Long): TwitchRewardOrder {
        val event = note.event
        val reward = event.obj("reward")
        val sentAtMs = note.sentAtMs ?: receivedAtMs
        return TwitchRewardOrder(
            id = event.string("id"),
            rewardId = reward.string("id"),
            rewardTitle = reward.optString("title"),
            userName = event.optString("user_name").ifBlank { event.optString("user_login") },
            redeemedAtMs = event.optTimeMs("redeemed_at") ?: sentAtMs,
            sentAtMs = sentAtMs,
            receivedAtMs = receivedAtMs,
        )
    }

    private companion object {
        const val TAG = "TwitchRewards"
        const val REDEMPTION = "channel.channel_points_custom_reward_redemption.add"
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 60_000L
        const val SHIFT_CAP = 6
    }
}
