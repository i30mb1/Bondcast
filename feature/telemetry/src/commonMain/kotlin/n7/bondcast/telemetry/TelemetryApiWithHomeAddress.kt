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

    override suspend fun send(server: TelemetryServer, session: String, offset: Long, body: ByteArray, timeoutMs: Long): SendResult {
        val home = homeOf(server)
        return origin.send(server.at(home), session, offset, body, timeoutMs).also {
            // по выбранному адресу не дошло — перед повтором выберем заново
            if (it == SendResult.Failed) route.failed(home)
        }
    }

    override suspend fun ping(server: TelemetryServer): TelemetryCheck {
        // человек нажал «Проверить» — ему нужен ответ про сейчас
        route.forget()
        return origin.ping(server.at(homeOf(server)))
    }

    private suspend fun homeOf(server: TelemetryServer): String? = server.home?.let { route.hostFor(it) }

    private fun TelemetryServer.at(host: String?): TelemetryServer =
        if (host == null || home == null) this else copy(address = TelemetryAddress(host, home.homePort))
}
