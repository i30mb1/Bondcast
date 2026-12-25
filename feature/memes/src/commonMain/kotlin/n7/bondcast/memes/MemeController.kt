package n7.bondcast.memes

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Награда канала. */
public data class RewardInfo(val id: String, val title: String, val cost: Int, val enabled: Boolean)

/**
 * Зритель потратил баллы.
 *
 * @param redeemedAtMs когда потратил, @param sentAtMs когда Twitch отправил событие — по часам Twitch.
 * @param receivedAtMs когда событие пришло — по часам телефона.
 * @param text что зритель написал к заказу, как есть: чистит его [ViewerMessages].
 */
public data class RewardOrder(
    val id: String,
    val rewardId: String,
    val rewardTitle: String,
    val userName: String,
    val redeemedAtMs: Long,
    val sentAtMs: Long,
    val receivedAtMs: Long,
    val text: String = "",
)

/**
 * [WAITING] — эфир включён, но зритель его сейчас не видит: переподключение или замершая картинка.
 * [NO_PICTURE] — зритель только слышит: камеры в эфире нет.
 */
public enum class AirState { OFF, LIVE, WAITING, NO_PICTURE }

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

/** Что стало с заказом. */
public enum class MemeFate {
    /** Мем начался: с этой секунды заказ сыгран, чем бы ни кончилось. */
    STARTED,
    PLAYED,

    /** Не сыграл или не доиграл, потому что так решил стример: нажал «Стоп» или выключил мемы. */
    STOPPED,

    /** Файлов этой награды на телефоне нет. */
    NO_MEME,

    /** Эфира нет или он так и не вернулся. После [STARTED] — связь оборвалась, и сообщение зрителя осталось непрочитанным. */
    NO_AIR,
    TOO_OLD,
    QUEUE_FULL,

    /**
     * Мем сломан или завис, и зритель от него ничего не получил. Или играть надо было только сообщение, а читать в нём нечего.
     * Или эффект на лицах не показался — даже если сообщение после него дошло.
     */
    FAILED,
}

public data class MemeOutcome(val orderId: String, val rewardId: String, val fate: MemeFate)

/** Мемы за баллы канала. Методы не ждут и не бросают, звать можно из любого потока. */
public interface MemeController {
    public val state: StateFlow<MemesState>

    /** Судьба каждого заказа из [order]: либо сразу отказ, либо [MemeFate.STARTED] и чем кончилось. */
    public val outcomes: SharedFlow<MemeOutcome>

    public fun order(order: RewardOrder)

    /** Больше не играть этот заказ. false — поздно: он уже играет или сыграл. Судьбы у снятого заказа не будет. */
    public suspend fun withdraw(orderId: String): Boolean

    /**
     * Во время эфира библиотека не качается, а заказы играют; вне эфира — наоборот. Отсюда же об эфире узнают донаты.
     *
     * @param unseenMs сколько до этой минуты зритель на самом деле уже ничего не получал: обрыв видно не сразу.
     */
    public fun air(state: AirState, unseenMs: Long = 0)

    /** Награды канала для панели; null — список неизвестен. Новый список сам обновляет библиотеку. */
    public fun rewards(all: List<RewardInfo>?)

    /** Обновить библиотеку. Идёт эфир — обновится после него. */
    public fun refresh(allowMetered: Boolean = false)

    /**
     * У каких наград читать сообщение вслух: действует сразу, на новые заказы. Список мемов берут только вне эфира, а перестать
     * читать чужие слова может понадобиться посреди него.
     */
    public fun speak(rewardIds: Set<String>)

    /** Проиграть мем для пробы, можно и вне эфира. */
    public fun tryOut(rewardId: String)

    /** Картинка для примера, когда мемам выбирают место, WebP. null — мемов с картинкой пока нет. */
    public suspend fun sample(): ByteArray?

    /** Оборвать только играющий мем, очередь идёт дальше. */
    public fun skip()

    /** «Стоп» всему, что звучит в эфире: оборвать и забыть очередь. Донаты, которые ждали, останутся в своём списке. */
    public fun stop()
}
