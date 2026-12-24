package n7.bondcast.donations

import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import n7.bondcast.secrets.SecretStore

/**
 * Номер приложения Bondcast в DonationAlerts, не секрет. Пусто — приложение там ещё не заведено: донатов нет ни в сети, ни на
 * экране. Завести — docs/donations.md.
 */
public const val DONATIONS_APP_ID: String = "24679"

/** Донаты стримера из DonationAlerts. Соединение держит сам телефон: компьютер в эфире не нужен. */
public interface DonationAlerts {

    public val state: StateFlow<DonationsState>

    /** Каждый донат приходит один раз, старые первыми. Бывшие до первого входа не приходят. */
    public val donations: SharedFlow<Donation>

    /** Дальше само, как только есть вход. Повторный вызов ничего не меняет. */
    public fun start()

    /**
     * Вход в браузере этого же телефона; ждёт, пока человек не закончит. Отмена — передумал.
     *
     * @param open открыть адрес. На iPhone — внутри приложения: уйди оно в фон, вернуться из браузера будет некуда.
     */
    public suspend fun login(open: (url: String) -> Unit): DonationsLogin

    public fun logout()
}

/**
 * @param http с плагином WebSockets. @param memory ключ открывает донаты стримера, поэтому хранилище — только защищённое.
 * @param appId номер приложения Bondcast в DonationAlerts, не секрет.
 */
internal fun donationAlerts(http: HttpClient, memory: SecretStore, appId: String): DonationAlerts = DonationAlertsWithLogging(
    DonationAlertsImpl(DonationsApi(http), { CentrifugoSocket.open(http, DonationsApi.SOCKET, it) }, memory, LoginPage(appId)),
)

internal const val MEMORY_NAME: String = "n7.bondcast.donations"
