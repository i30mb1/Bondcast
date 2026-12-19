package n7.bondcast.bonding

import n7.bondcast.home.HomeServer

/** @param home тот же сервер в домашней сети; null — домашнего адреса не знаем, все линки идут на [host]. */
public data class SrtlaTarget(
    val host: String,
    val port: Int,
    val home: HomeServer? = null,
)
