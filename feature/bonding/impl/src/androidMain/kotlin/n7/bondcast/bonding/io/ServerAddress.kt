package n7.bondcast.bonding.io

import android.net.InetAddresses
import android.net.Network
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * Адрес сервера глазами каждой сети: в сотовой без IPv4 он свой, поэтому имя спрашиваем у неё самой.
 *
 * Сеть без связи отвечает на такой вопрос десятки секунд. В io-потоке это остановило бы и те линки, что
 * работают, поэтому у каждого вопроса свой поток.
 */
internal class ServerAddress(private val host: String, private val fallback: InetAddress?) {

    fun resolve(network: Network, onReady: (InetAddress) -> Unit) {
        // адрес цифрами узнавать не у кого
        if (InetAddresses.isNumericAddress(host)) return onReady(InetAddresses.parseNumericAddress(host))
        thread(isDaemon = true, name = "srtla-dns") {
            (runCatching { network.getByName(host) }.getOrNull() ?: fallback)?.let(onReady)
        }
    }
}
