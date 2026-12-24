package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.logging.Log
import kotlin.math.min
import kotlin.time.Clock

internal class TwitchRewardsImpl(
    private val session: TwitchSession,
    private val connection: EventSubConnection,
    private val api: RewardsApi,
) : TwitchRewards {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = MutableStateFlow(false)
    private val asked = MutableStateFlow(0)

    override val access: StateFlow<RewardsAccess> =
        session.authState.map { it.rewardsAccess }.stateIn(scope, SharingStarted.Eagerly, session.authState.value.rewardsAccess)

    override val channel: StateFlow<TwitchChannel?> =
        session.authState.map { ownChannel() }.stateIn(scope, SharingStarted.Eagerly, ownChannel())

    private val _rewards = MutableStateFlow<List<TwitchReward>?>(null)
    override val rewards: StateFlow<List<TwitchReward>?> = _rewards.asStateFlow()

    private val _orders = MutableSharedFlow<TwitchRewardOrder>(extraBufferCapacity = 64)
    override val orders: SharedFlow<TwitchRewardOrder> = _orders.asSharedFlow()

    private val _connections = MutableStateFlow(0)
    override val connections: StateFlow<Int> = _connections.asStateFlow()

    /** Список спрашивают двумя запросами: пока идут одни, другие не должны положить поверх старое. */
    private val listTurn = Mutex()

    override fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        // слушаем раньше, чем подписываемся: первый заказ приходит сразу
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.notifications.collect(::onNotification) }
        connection.start()
        scope.launch { connection.state.collect { state -> if (state == EventSubState.Live) _connections.update { it + 1 } } }
        scope.launch { follow() }
    }

    override fun refresh() {
        asked.update { it + 1 }
    }

    override suspend fun reload(): TwitchReply<List<TwitchReward>> = listTurn.withLock {
        val userId = session.userId
        api.rewards().also { reply ->
            // пока спрашивали, могли войти в другой аккаунт
            if (reply is TwitchReply.Done && session.userId == userId) _rewards.value = reply.value
        }
    }

    override suspend fun create(fields: RewardFields): TwitchReply<TwitchReward> = explained(api.create(fields), fields).also(::put)

    override suspend fun change(rewardId: String, fields: RewardFields): TwitchReply<TwitchReward> =
        explained(api.change(rewardId, fields), fields, rewardId).also(::put)

    override suspend fun delete(rewardId: String): TwitchReply<Unit> = api.delete(rewardId).also { if (it is TwitchReply.Done) drop(rewardId) }

    override suspend fun openOrders(rewardId: String): TwitchReply<List<TwitchRedemption>> = api.openOrders(rewardId)

    override suspend fun redemptions(rewardId: String, orderIds: List<String>): TwitchReply<List<TwitchRedemption>> =
        api.redemptions(rewardId, orderIds)

    override suspend fun finish(rewardId: String, orderIds: List<String>, refund: Boolean): TwitchReply<Set<String>> =
        api.finish(rewardId, orderIds, refund)

    /** Слова отказа Twitch может и поменять: тогда причину видно по самому списку. */
    private suspend fun explained(reply: TwitchReply<TwitchReward>, fields: RewardFields, rewardId: String? = null): TwitchReply<TwitchReward> {
        if (reply != TwitchReply.Refused(RewardRefusal.BAD)) return reply
        val others = (reload() as? TwitchReply.Done)?.value.orEmpty().filter { it.id != rewardId }
        return when {
            fields.title != null && others.any { it.title.trim().equals(fields.title.trim(), ignoreCase = true) } ->
                TwitchReply.Refused(RewardRefusal.TITLE_TAKEN)

            rewardId == null && others.size >= MAX_REWARDS -> TwitchReply.Refused(RewardRefusal.NO_ROOM)
            else -> reply
        }
    }

    private fun put(reply: TwitchReply<TwitchReward>) {
        if (reply is TwitchReply.Done) put(reply.value)
    }

    private fun put(reward: TwitchReward) = edit { all -> if (all.any { it.id == reward.id }) all.map { if (it.id == reward.id) reward else it } else all + reward }

    private fun drop(rewardId: String) = edit { all -> all.filter { it.id != rewardId } }

    private fun edit(change: (List<TwitchReward>) -> List<TwitchReward>) {
        _rewards.update { it?.let(change) }
        // список как раз спрашивают: ответ может оказаться старше этой правки
        if (listTurn.isLocked) refresh()
    }

    private fun ownChannel(): TwitchChannel? {
        val id = session.userId ?: return null
        return session.login?.let { TwitchChannel(id, it) }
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
                SUBSCRIPTIONS.forEach { type ->
                    connection.register(EventSubSubscription(type, "1", buildJsonObject { put("broadcaster_user_id", userId) }, userId))
                }
                asked.collectLatest { load() }
            }
    }

    private suspend fun load() {
        var failures = 0
        while (true) {
            when (val reply = reload()) {
                is TwitchReply.Done -> return

                // отказ прежний список не стирает: награды от него не исчезли
                is TwitchReply.Refused -> return Unit.also { Log.w(TAG, "наград не отдают: ${reply.why}") }

                is TwitchReply.Failed -> Log.w(TAG, "награды не узнали: ${reply.cause}")
            }
            delay(min(MAX_DELAY_MS, FIRST_DELAY_MS shl min(failures++, SHIFT_CAP)))
        }
    }

    private fun onNotification(note: EventSubNotification) {
        if (note.type !in SUBSCRIPTIONS) return
        val receivedAtMs = Clock.System.now().toEpochMilliseconds()
        runCatching {
            when (note.type) {
                REDEMPTION -> _orders.tryEmit(order(note, receivedAtMs))

                // у награды с паузой или пределом это событие приходит на каждый заказ: список целиком ради него не спрашиваем
                REWARD_UPDATE -> {
                    val fresh = RewardsApi.reward(note.event)
                    val known = _rewards.value?.firstOrNull { it.id == fresh.id }
                    if (known == null) refresh() else put(fresh.copy(managed = known.managed))
                }

                REWARD_REMOVE -> drop(note.event.string("id"))

                // своя ли она, событие не говорит
                else -> refresh()
            }
        }.onFailure { Log.w(TAG, "не разобрали ${note.type} из сообщения ${note.messageId}: $it") }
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
            cost = reward.optInt("cost", 0),
        )
    }

    private companion object {
        const val TAG = "TwitchRewards"
        const val REDEMPTION = "channel.channel_points_custom_reward_redemption.add"
        const val REWARD_ADD = "channel.channel_points_custom_reward.add"
        const val REWARD_UPDATE = "channel.channel_points_custom_reward.update"
        const val REWARD_REMOVE = "channel.channel_points_custom_reward.remove"
        val SUBSCRIPTIONS = listOf(REDEMPTION, REWARD_ADD, REWARD_UPDATE, REWARD_REMOVE)

        /** Предел Twitch на канал, вместе с выключенными. */
        const val MAX_REWARDS = 50
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 60_000L
        const val SHIFT_CAP = 6
    }
}
