package n7.bondcast.rewards

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import n7.bondcast.memes.AirState

/** Что с заказом и баллами за него. */
@Serializable
public enum class OrderState {
    /** Ещё может сыграть — здесь или на другом телефоне. */
    @SerialName("waiting")
    WAITING,

    @SerialName("played")
    PLAYED,

    @SerialName("failed")
    FAILED,

    /** Возврат начат: такой заказ больше не играет, даже если Twitch ещё не ответил. */
    @SerialName("refunding")
    REFUNDING,

    @SerialName("refunded")
    REFUNDED,

    /** Баллы списаны окончательно, вернуть их уже нельзя. */
    @SerialName("closed")
    CLOSED,
}

/**
 * @param canRefund баллы можно вернуть отсюда. Нет у чужих наград — там только сайт Twitch — и у законченных заказов.
 * @param isAuto баллы вернуло само приложение: мем не сыграл.
 */
public data class RecentMeme(
    val orderId: String,
    val title: String,
    val userName: String,
    val state: OrderState,
    val isOurs: Boolean,
    val canRefund: Boolean,
    val isAuto: Boolean,
)

/** @param recent последние заказы мемов, новые первыми. @param queueUrl очередь заказов на сайте Twitch; null — не вошли. */
public data class RewardsState(val recent: List<RecentMeme> = emptyList(), val queueUrl: String? = null)

/**
 * Заказы за баллы: отдаёт их мемам, помнит, чем каждый кончился, и возвращает баллы за несыгранные. Методы не ждут и не
 * бросают, звать можно из любого потока.
 */
public interface RewardDesk {
    public val state: StateFlow<RewardsState>

    /** Начать слушать заказы. Звать до [n7.bondcast.chat.twitch.TwitchRewards.start]: первый заказ приходит сразу. */
    public fun start()

    /** Эфир. Мемам его состояние передаёт тоже стол: кто в эфире, должен знать раньше, чем придёт судьба заказов. */
    public fun air(state: AirState, unseenMs: Long = 0)

    /** Приложение на экране: панель может им распоряжаться. */
    public fun onScreen(on: Boolean)

    /** Стример решил вернуть баллы. */
    public fun refund(orderId: String)
}
