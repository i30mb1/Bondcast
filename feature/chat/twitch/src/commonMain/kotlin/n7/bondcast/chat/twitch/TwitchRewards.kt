package n7.bondcast.chat.twitch

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Пускает ли Twitch к делам канала: к наградам, к голосованию. */
public enum class TwitchAccess {
    LOGGED_OUT,

    /** Вошли ещё без нужного права: нужен новый вход, прежний тем временем работает. */
    NEEDS_LOGIN,
    READY,
}

/** Свой канал. */
public data class TwitchChannel(val id: String, val login: String)

/**
 * Награда за баллы канала. Ноль в [cooldownSec], [maxPerStream] и [maxPerUser] — без ограничения.
 *
 * @param managed награду создал Bondcast. Остальные Twitch не даёт ни менять, ни возвращать за них баллы.
 * @param color `#RRGGBB` или пусто. @param input зритель пишет текст к заказу. @param image своя картинка; null — её нет.
 */
public data class TwitchReward(
    val id: String,
    val title: String,
    val cost: Int,
    val enabled: Boolean,
    val managed: Boolean = false,
    val prompt: String = "",
    val color: String = "",
    val input: Boolean = false,
    val paused: Boolean = false,
    val cooldownSec: Int = 0,
    val maxPerStream: Int = 0,
    val maxPerUser: Int = 0,
    val image: String? = null,
)

/** Что задать награде; null — не трогать, а у новой награды — оставить на усмотрение Twitch. */
public data class RewardFields(
    val title: String? = null,
    val cost: Int? = null,
    val enabled: Boolean? = null,
    val prompt: String? = null,
    val color: String? = null,
    val input: Boolean? = null,
    val cooldownSec: Int? = null,
    val maxPerStream: Int? = null,
    val maxPerUser: Int? = null,
)

/**
 * Зритель потратил баллы.
 *
 * @param id номер заказа. @param redeemedAtMs когда потратил и @param sentAtMs когда Twitch об этом сообщил — по часам Twitch.
 * @param receivedAtMs когда сообщение пришло, по часам телефона.
 * @param text что зритель написал к заказу; пусто — награда текста не просит.
 */
public data class TwitchRewardOrder(
    val id: String,
    val rewardId: String,
    val rewardTitle: String,
    val userName: String,
    val redeemedAtMs: Long,
    val sentAtMs: Long,
    val receivedAtMs: Long,
    val cost: Int = 0,
    val text: String = "",
)

/** Чем кончился заказ на самом Twitch. */
public enum class RedemptionStatus {
    /** Ещё ждёт: можно и вернуть баллы, и закрыть. */
    OPEN,
    REFUNDED,
    CLOSED,
}

/** Заказ, как его помнит Twitch. @param text что зритель к нему написал. */
public data class TwitchRedemption(
    val id: String,
    val userName: String,
    val cost: Int,
    val redeemedAtMs: Long,
    val status: RedemptionStatus,
    val text: String = "",
)

public enum class RewardRefusal {
    /** Нужен новый вход. */
    LOGIN,

    /** Награду создал не Bondcast. */
    NOT_OURS,

    /** Награды больше нет. */
    GONE,
    TITLE_TAKEN,

    /** На канале уже 50 наград. */
    NO_ROOM,

    /** Название или описание не пропустил AutoMod. */
    REJECTED,

    /** Баллов у канала нет: они только у партнёров и компаньонов. */
    NO_POINTS,
    BAD,
}

public sealed interface TwitchReply<out T> {
    public data class Done<T>(val value: T) : TwitchReply<T>

    /** Twitch отказал: повторять то же самое незачем. */
    public data class Refused(val why: RewardRefusal) : TwitchReply<Nothing>

    /** Сбой связи или самого Twitch: повторить позже. Дошла ли просьба, неизвестно. */
    public data class Failed(val cause: String) : TwitchReply<Nothing>
}

/** Награды своего канала и заказы зрителей. От чата не зависит: работает и когда он выключен. */
public interface TwitchRewards {

    public val access: StateFlow<TwitchAccess>

    /** null — не вошли. */
    public val channel: StateFlow<TwitchChannel?>

    /** null — список неизвестен: ещё не спросили, нет сети или у канала нет баллов. */
    public val rewards: StateFlow<List<TwitchReward>?>

    public val orders: SharedFlow<TwitchRewardOrder>

    /** Растёт с каждым новым соединением. Заказы, пришедшие в разрыв, Twitch не повторяет: их видно только в [openOrders]. */
    public val connections: StateFlow<Int>

    /** Дальше само: подписка появляется, как только есть вход с нужным правом. Повторный вызов ничего не меняет. */
    public fun start()

    /** Список наград могли поменять на сайте — спросить снова. */
    public fun refresh()

    /** То же, но дождаться ответа. Удался — [rewards] уже новый. */
    public suspend fun reload(): TwitchReply<List<TwitchReward>>

    public suspend fun create(fields: RewardFields): TwitchReply<TwitchReward>

    public suspend fun change(rewardId: String, fields: RewardFields): TwitchReply<TwitchReward>

    /** Незакрытые заказы этой награды Twitch закроет без возврата баллов. */
    public suspend fun delete(rewardId: String): TwitchReply<Unit>

    /** Все незакрытые заказы награды, старые первыми. */
    public suspend fun openOrders(rewardId: String): TwitchReply<List<TwitchRedemption>>

    /** Заказы по номерам, до 50. Кого в ответе нет, того не знает и Twitch. */
    public suspend fun redemptions(rewardId: String, orderIds: List<String>): TwitchReply<List<TwitchRedemption>>

    /**
     * Вернуть баллы или закрыть заказы, до 50 одной награды.
     *
     * @return у кого вышло; остальные к этому времени уже были закрыты.
     */
    public suspend fun finish(rewardId: String, orderIds: List<String>, refund: Boolean): TwitchReply<Set<String>>
}

internal fun twitchRewards(session: TwitchSession, connection: EventSubConnection, api: TwitchApi): TwitchRewards =
    TwitchRewardsWithLogging(TwitchRewardsImpl(session, connection, RewardsApi(HelixAsk(session, api, TwitchConfig.SCOPE_REDEMPTIONS))))
