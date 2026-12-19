package n7.bondcast.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive

/**
 * Сеть iOS — интерфейс с его адресом: сокет привязан к нему, как Network.bindSocket на Android.
 *
 * Первое обращение к домашнему адресу покажет системный вопрос про локальную сеть. Пока на него не ответили или отказали,
 * соединение не открывается — для нас это «домашний адрес молчит», эфир идёт на внешний.
 */
public class IosHomeNetwork(private val interfaceName: String, address: String) : HomeNetwork {

    override val key: Any = "$interfaceName/$address"

    override suspend fun exchange(host: String, port: Int, request: ByteArray): ByteArray? {
        val work = detached.async { tcpExchange(interfaceName, host, port, request, isActive = { isActive }) }
        try {
            return work.await()
        } finally {
            work.cancel()
        }
    }

    private companion object {
        // отдельно от спросившего: узнать адрес по имени без сети — десятки секунд, и прервать это нельзя
        val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** @param network домашняя сеть, через которую телефон сейчас ходит в интернет; null — её нет. */
public fun homeRoute(search: HomeSearch, network: () -> HomeNetwork?): HomeRoute = HomeRouteImpl(search, network)
