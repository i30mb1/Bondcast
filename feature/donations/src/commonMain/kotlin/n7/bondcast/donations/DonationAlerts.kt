package n7.bondcast.donations

import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Донаты стримера из DonationAlerts. Соединение держит сам телефон: компьютер в эфире не нужен. */
public interface DonationAlerts {

    public val state: StateFlow<DonationsState>

    /** Каждый донат приходит один раз, старые первыми. Бывшие до первого входа не приходят. */
    public val donations: SharedFlow<Donation>

    /** Дальше само, как только есть вход. Повторный вызов ничего не меняет. */
    public fun start()

    /** @param token ключ, с которым DonationAlerts вернул человека после входа. */
    public fun login(token: String)

    public fun logout()
}

/** Что помнится между запусками. Ключ открывает донаты стримера, поэтому хранилище — только защищённое. */
internal interface DonationsMemory {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun clear(key: String)
}

/** @param http с плагином WebSockets. */
internal fun donationAlerts(http: HttpClient, memory: DonationsMemory): DonationAlerts =
    DonationAlertsWithLogging(DonationAlertsImpl(DonationsApi(http), { CentrifugoSocket.open(http, DonationsApi.SOCKET, it) }, memory))
