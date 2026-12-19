package n7.bondcast.obs

import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.isLocalNetworkHost
import kotlin.concurrent.Volatile

/**
 * По какому адресу искать OBS: дома — по домашнему, если там правда отвечает свой сервер, иначе по основному. Многие роутеры
 * не пускают из дома на собственный внешний адрес, а с улицы не открыть домашний.
 */
internal class ObsRoute(private val route: HomeRoute) {

    private class Asked(val home: String?)

    @Volatile
    private var asked: Asked? = null

    /** Пустая строка — адреса нет. */
    suspend fun hostFor(settings: StreamSettings): String {
        asked = null
        val own = settings.obsHost
        val server = settings.homeServer ?: return own
        // прежние версии писали в пульт адрес сервера, поэтому своим считаем только другой адрес
        val besideServer = own.isBlank() || own == server.outsideHost || own in server.hosts
        if (!besideServer && !isLocalNetworkHost(own)) return own
        val home = route.hostFor(server)
        asked = Asked(home)
        return when {
            // не дома: по этому адресу может оказаться чужое устройство
            home == null -> server.outsideHost
            besideServer -> home
            else -> own
        }
    }

    /** По адресу, который дал [hostFor], OBS не ответил: в следующий раз выбираем заново, человек мог прийти домой. */
    fun failed() {
        asked?.let { route.failed(it.home) }
    }
}
