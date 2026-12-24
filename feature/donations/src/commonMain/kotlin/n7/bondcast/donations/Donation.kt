package n7.bondcast.donations

/**
 * @param userName пусто — зритель не назвался. @param text пусто, если донат голосовой: тогда запись лежит по [voiceUrl].
 * @param ownAmount та же сумма в валюте стримера; null — сервис её не прислал, и сравнивать можно только в [currency].
 * @param isLate пришёл, пока не было связи, и узнали о нём только из истории.
 */
public data class Donation(
    val id: Long,
    val userName: String,
    val text: String,
    val amount: Double,
    val currency: String,
    val ownAmount: Double? = null,
    val voiceUrl: String? = null,
    val isLate: Boolean = false,
)

public enum class DonationsLogin {
    DONE,

    /** Человек не дал разрешения. */
    REFUSED,

    /** За отведённое время никто не вернулся: скорее всего, страницу просто закрыли. */
    ABANDONED,

    /** Страницу для возврата открыть не вышло. */
    FAILED,
}

public enum class DonationsState {
    LOGGED_OUT,
    CONNECTING,
    LIVE,

    /** Ключ отозвали или вышел его срок: нужен новый вход. */
    NEEDS_LOGIN,
}
