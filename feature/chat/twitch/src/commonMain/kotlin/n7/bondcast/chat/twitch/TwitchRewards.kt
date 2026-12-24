package n7.bondcast.chat.twitch

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Пускает ли Twitch к наградам канала. */
public enum class RewardsAccess {
    LOGGED_OUT,

    /** Вошли ещё без права на награды: нужен новый вход, прежний тем временем работает. */
    NEEDS_LOGIN,
    READY,
}

/** Награда за баллы канала. */
public data class TwitchReward(val id: String, val title: String, val cost: Int, val enabled: Boolean)

/**
 * Зритель потратил баллы.
 *
 * @param id номер заказа. @param redeemedAtMs когда потратил и @param sentAtMs когда Twitch об этом сообщил — по часам Twitch.
 * @param receivedAtMs когда сообщение пришло, по часам телефона.
 */
public data class TwitchRewardOrder(
    val id: String,
    val rewardId: String,
    val rewardTitle: String,
    val userName: String,
    val redeemedAtMs: Long,
    val sentAtMs: Long,
    val receivedAtMs: Long,
)

/** Награды своего канала и заказы зрителей. От чата не зависит: работает и когда он выключен. */
public interface TwitchRewards {

    public val access: StateFlow<RewardsAccess>

    /** null — список неизвестен: ещё не спросили, нет сети или у канала нет баллов. */
    public val rewards: StateFlow<List<TwitchReward>?>

    public val orders: SharedFlow<TwitchRewardOrder>

    /** Дальше само: подписка появляется, как только есть вход с нужным правом. Повторный вызов ничего не меняет. */
    public fun start()

    /** Список наград могли поменять на сайте — спросить снова. */
    public fun refresh()
}

internal fun twitchRewards(session: TwitchSession, connection: EventSubConnection, api: TwitchApi): TwitchRewards =
    TwitchRewardsWithLogging(TwitchRewardsImpl(session, connection, api))
