package n7.bondcast.alerts

import kotlinx.coroutines.flow.StateFlow
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState

public enum class DonationStatus {
    /** Ждёт своей очереди или пока зритель снова увидит эфир. */
    WAITING,
    PLAYING,
    SHOWN,

    /** Камеры в эфире не было: зритель его только слышал. */
    HEARD,
    NOT_SHOWN,
}

/**
 * Донат в списке — тем же текстом, что и в эфире: без мата и ссылок.
 *
 * @param name пусто — зритель не назвался. @param amount уже со знаком валюты. @param text пусто — без сообщения или [isVoice].
 * @param atMs когда пришёл, по часам телефона.
 */
public data class DonationItem(
    val id: Long,
    val name: String,
    val amount: String,
    val text: String,
    val isVoice: Boolean,
    val atMs: Long,
    val status: DonationStatus,
)

/**
 * @param isAvailable донаты в этой сборке есть. false — ничего о них не показывать.
 * @param login вход и связь с DonationAlerts. @param recent последние сто, новые первыми.
 */
public data class DonationDeskState(
    val isAvailable: Boolean = false,
    val login: DonationsState = DonationsState.LOGGED_OUT,
    val playing: DonationItem? = null,
    val waiting: Int = 0,
    val recent: List<DonationItem> = emptyList(),
)

/**
 * Донаты в эфире: карточка в кадре, звук из динамика и список последних. Выключатель — `StreamSettings.donationsEnabled`,
 * чтение вслух — `donationsVoice`, громкость общая с мемами. Что сейчас с эфиром, донаты узнают от общей очереди
 * (`StageLine.air`). Методы не ждут и не бросают, звать можно из любого потока.
 */
public interface DonationDesk {
    public val state: StateFlow<DonationDeskState>

    /** Один раз, на старте приложения. */
    public fun start()

    /** Приложение на экране: новый донат сыграет стримеру и без эфира. Зритель его не видел, поэтому в эфире он сыграет снова. */
    public fun onScreen(on: Boolean)

    /** Сыграть донат из списка ещё раз. Вне эфира его увидит только стример, и отметка не изменится. */
    public fun replay(id: Long)

    /** Оборвать только играющий донат, очередь идёт дальше. */
    public fun skip()

    /** «Стоп» всему, что звучит в эфире, и мемам тоже. Донаты, которые ждали, остаются в списке непоказанными. */
    public fun stop()

    /** Вход в браузере этого же телефона; ждёт, пока человек не закончит. @param open открыть адрес. */
    public suspend fun login(open: (url: String) -> Unit): DonationsLogin

    public fun logout()
}
