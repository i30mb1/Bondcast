package n7.bondcast.stream

import kotlinx.coroutines.CancellationException
import n7.bondcast.home.HOME_SRT_PORT
import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.StreamSettings

/**
 * SRT без бондинга: перед каждым подключением выбирает, идти домой или на внешний адрес. Ушли из дома — соединение
 * оборвётся вместе с Wi-Fi, и следующее уже пойдёт наружу.
 *
 * С бондингом адреса выбирают сами линки, а сюда приходит вход в бондинг на самом телефоне.
 */
public class StreamEngineWithHomeAddress(
    private val delegate: StreamEngine,
    private val route: HomeRoute,
) : StreamEngine by delegate {

    override suspend fun startStream(settings: StreamSettings) {
        val server = if (settings.bondingEnabled) null else settings.homeServer
        if (server == null) return delegate.startStream(settings)
        val home = route.hostFor(server)
        try {
            delegate.startStream(if (home == null) settings else settings.copy(host = home, port = HOME_SRT_PORT))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            route.forget()
            throw e
        }
    }

    /** Оборвалось — значит, у сети что-то поменялось, и прежнему выбору веры нет. */
    override suspend fun awaitDisconnect() {
        delegate.awaitDisconnect()
        route.forget()
    }
}
