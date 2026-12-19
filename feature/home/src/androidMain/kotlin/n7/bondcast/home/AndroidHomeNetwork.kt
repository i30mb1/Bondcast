package n7.bondcast.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/** Сеть Android: сокет привязан к ней, поэтому вопрос домашнему адресу не уйдёт через сотовую. */
public class AndroidHomeNetwork(private val network: Network) : HomeNetwork {

    // у каждого подключения к Wi-Fi объект новый, даже если сеть та же
    override val key: Any get() = network

    override suspend fun exchange(host: String, port: Int, request: ByteArray): ByteArray? = tcpExchange(
        host,
        port,
        request,
        open = { network.socketFactory.createSocket() },
        resolve = network::getByName,
    )
}

public fun homeRoute(context: Context, search: HomeSearch): HomeRoute {
    val manager = context.connectivity()
    return HomeRouteImpl(search, network = { manager.activeNetwork?.takeIf(manager::mayBeHome)?.let(::AndroidHomeNetwork) })
}

/**
 * Спрашивает через Wi-Fi или кабель, даже если главная сеть сейчас сотовая: так бывает, когда дома пропал интернет, а
 * бондинг всё равно идёт через обе.
 */
public fun homeProbe(context: Context, search: HomeSearch): HomeProbe {
    val manager = context.connectivity()
    return homeProbe(search) {
        @Suppress("DEPRECATION") // замена — подписка на сети, а вопрос разовый
        (listOfNotNull(manager.activeNetwork) + manager.allNetworks).firstOrNull(manager::mayBeHome)?.let(::AndroidHomeNetwork)
    }
}

private fun Context.connectivity(): ConnectivityManager =
    requireNotNull(applicationContext.getSystemService(ConnectivityManager::class.java))

private fun ConnectivityManager.mayBeHome(network: Network): Boolean {
    val capabilities = getNetworkCapabilities(network) ?: return false
    return HOME_TRANSPORTS.any(capabilities::hasTransport)
}

private val HOME_TRANSPORTS = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)
