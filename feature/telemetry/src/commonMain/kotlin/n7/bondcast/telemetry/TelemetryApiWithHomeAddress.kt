package n7.bondcast.telemetry

import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck

/**
 * Дома шлёт на домашний адрес, на улице — на внешний. Многие роутеры не пускают из дома на собственный внешний адрес, и
 * данные застревали бы на телефоне, пока человек дома.
 */
internal class TelemetryApiWithHomeAddress(
    private val origin: TelemetryApi,
    private val route: HomeRoute,
) : TelemetryApi {

    override suspend fun send(server: TelemetryServer, session: String, offset: Long, body: ByteArray, timeoutMs: Long): SendResult =
        origin.send(nearest(server), session, offset, body, timeoutMs).also {
            // по выбранному адресу не дошло — перед повтором выберем заново
            if (it == SendResult.Failed) route.forget()
        }

    override suspend fun ping(server: TelemetryServer): TelemetryCheck {
        // человек нажал «Проверить» — ему нужен ответ про сейчас
        route.forget()
        return origin.ping(nearest(server))
    }

    private suspend fun nearest(server: TelemetryServer): TelemetryServer {
        val home = server.home ?: return server
        val host = route.hostFor(home) ?: return server
        return server.copy(address = TelemetryAddress(host, home.homePort))
    }
}
