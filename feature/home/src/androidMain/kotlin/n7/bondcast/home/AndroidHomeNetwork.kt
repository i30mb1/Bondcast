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
    val manager = requireNotNull(context.applicationContext.getSystemService(ConnectivityManager::class.java))
    return HomeRouteImpl(
        search,
        network = {
            manager.activeNetwork?.takeIf { network ->
                val capabilities = manager.getNetworkCapabilities(network)
                capabilities != null && HOME_TRANSPORTS.any(capabilities::hasTransport)
            }?.let(::AndroidHomeNetwork)
        },
    )
}

private val HOME_TRANSPORTS = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)
