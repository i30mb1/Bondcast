package n7.bondcast.settings

import n7.bondcast.home.homeAddresses

/**
 * Адреса на экране настроек и что с ними делает QR-код.
 *
 * @param host основной адрес сервера. @param homeHost он же в домашней сети.
 * @param obsHost адрес пульта OBS; пусто — OBS на том же компьютере, что и сервер, как у большинства.
 */
internal data class ServerAddresses(val host: String, val homeHost: String, val obsHost: String) {

    /** Код из самого OBS: там адрес компьютера в домашней сети и ничего про сервер. */
    fun withObsCode(obs: String): ServerAddresses = when {
        // домашнего адреса нет — сервер, скорее всего, тут же, и другого его адреса взять негде
        homeAddresses(homeHost).isEmpty() -> copy(host = obs, obsHost = "")
        isServer(obs) -> copy(obsHost = "")
        else -> copy(obsHost = obs)
    }

    fun isServer(address: String): Boolean = address == host || address in homeAddresses(homeHost)

    /** Код из панели сервера. [carriesObs] — в нём есть и пульт, а он стоит рядом с сервером. */
    fun withServerCode(host: String, homeHost: String?, carriesObs: Boolean): ServerAddresses =
        ServerAddresses(host, homeHost.orEmpty(), if (carriesObs) "" else obsHost)
}

/** Прежние версии писали адрес сервера и в пульт — такой адрес своим не считаем. */
internal fun StreamSettings.serverAddresses(): ServerAddresses =
    ServerAddresses(srtlaHost.ifBlank { obsHost.ifBlank { host } }, homeHost, obsHost = "").let {
        if (it.isServer(obsHost)) it else it.copy(obsHost = obsHost)
    }
