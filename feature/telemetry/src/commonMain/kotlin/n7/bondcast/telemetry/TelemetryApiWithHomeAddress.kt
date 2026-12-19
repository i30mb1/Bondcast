package n7.bondcast.telemetry

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
        val home = homeOf(server)
        val answer = origin.ping(server.at(home))
        return if (answer == TelemetryCheck.NO_ANSWER && home == null && refusesPasswordAtHome(server)) TelemetryCheck.WRONG_PASSWORD else answer
    }

    /**
     * Пароль на сервере сменили, а внешний адрес из дома не открывается: без этого вопроса вышло бы «сервер не отвечает», и
     * человек пошёл бы чинить роутер. Данных по этим адресам не шлём, верим только отказу.
     */
    private suspend fun refusesPasswordAtHome(server: TelemetryServer): Boolean = coroutineScope {
        server.home?.hosts.orEmpty()
            .map { host -> async { origin.ping(server.at(host)) == TelemetryCheck.WRONG_PASSWORD } }
            .awaitAll()
            .any { it }
    }

    private suspend fun homeOf(server: TelemetryServer): String? = server.home?.let { route.hostFor(it) }

    private fun TelemetryServer.at(host: String?): TelemetryServer =
        if (host == null || home == null) this else copy(address = TelemetryAddress(host, home.homePort))
}
