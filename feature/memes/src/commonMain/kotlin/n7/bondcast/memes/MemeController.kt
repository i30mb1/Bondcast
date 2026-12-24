package n7.bondcast.memes

import kotlinx.coroutines.flow.StateFlow

/** Награда канала. */
public data class RewardInfo(val id: String, val title: String, val cost: Int, val enabled: Boolean)

/**
 * Зритель потратил баллы.
 *
 * @param redeemedAtMs когда потратил, @param sentAtMs когда Twitch отправил событие — по часам Twitch.
 * @param receivedAtMs когда событие пришло — по часам телефона.
 */
public data class RewardOrder(
    val id: String,
    val rewardId: String,
    val rewardTitle: String,
    val userName: String,
    val redeemedAtMs: Long,
    val sentAtMs: Long,
    val receivedAtMs: Long,
)

/** [WAITING] — эфир включён, но зритель его сейчас не видит: переподключение или замершая картинка. */
public enum class AirState { OFF, LIVE, WAITING }

/** @param userName пусто — это проба, а не заказ зрителя. */
public data class MemeOnAir(val title: String, val userName: String, val hasSound: Boolean)

public enum class LibraryFailure {
    /** Своего сервера нет или телефон не знает его пароля. */
    NO_SERVER,
    NO_ANSWER,
    WRONG_PASSWORD,

    /** Сервер прежней версии: про мемы он ещё не знает. */
    OLD_SERVER,

    /** Сервер ответил, а панель за ним молчит. */
    PANEL_OFF,

    /** На телефоне мало места. */
    NO_SPACE,

    /** Мемов больше, чем телефон согласен хранить. */
    TOO_BIG,

    /** Файл приходит не тем, что обещал список. */
    BROKEN_FILE,
}

/** Что с библиотекой на телефоне. При любом состоянии прежние мемы ([MemesState.items]) остаются в деле. */
public sealed interface LibraryState {
    public data object Empty : LibraryState
    public data class Ready(val count: Int) : LibraryState

    /** Скачано [done] мемов из [total]. `total = 0` — ещё спрашиваем список. */
    public data class Loading(val done: Int, val total: Int) : LibraryState

    /** Сеть платная: скачать [bytes] байт — только с согласия, `refresh(allowMetered = true)`. */
    public data class NeedsConsent(val bytes: Long) : LibraryState
    public data class Failed(val reason: LibraryFailure) : LibraryState
}

public data class MemeItem(val rewardId: String, val title: String)

/**
 * @param items мемы, готовые играть прямо сейчас.
 * @param waiting сколько заказов ждёт очереди. @param dropped сколько за этот эфир отброшено.
 */
public data class MemesState(
    val library: LibraryState = LibraryState.Empty,
    val items: List<MemeItem> = emptyList(),
    val playing: MemeOnAir? = null,
    val waiting: Int = 0,
    val dropped: Int = 0,
)

/** Мемы за баллы канала. Методы не ждут и не бросают, звать можно из любого потока. */
public interface MemeController {
    public val state: StateFlow<MemesState>

    public fun order(order: RewardOrder)

    /** Во время эфира библиотека не качается, а заказы играют; вне эфира — наоборот. */
    public fun air(state: AirState)

    /** Награды канала для панели; null — список неизвестен. Новый список сам обновляет библиотеку. */
    public fun rewards(all: List<RewardInfo>?)

    /** Обновить библиотеку. Идёт эфир — обновится после него. */
    public fun refresh(allowMetered: Boolean = false)

    /** Проиграть мем для пробы, можно и вне эфира. */
    public fun tryOut(rewardId: String)

    /** Оборвать текущий мем и забыть очередь. */
    public fun stop()
}
