package n7.bondcast.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * @param network главная сеть телефона; null — домашней она быть не может (сотовая или сети нет).
 */
internal class HomeRouteImpl(
    private val search: HomeSearch,
    private val network: () -> HomeNetwork?,
    private val time: TimeSource = TimeSource.Monotonic,
) : HomeRoute {

    private class Known(val key: Any, val server: HomeServer, val host: String?, val at: TimeMark)

    private val known = MutableStateFlow<Known?>(null)

    // эфир и данные о нём спрашивают одновременно — проверка одна на всех
    private val lock = Mutex()

    override suspend fun hostFor(server: HomeServer): String? = lock.withLock {
        val via = network() ?: return null
        known.value?.let { last ->
            val fresh = last.at.elapsedNow() < if (last.host == null) ABSENT_TTL else PRESENT_TTL
            if (fresh && last.key == via.key && last.server == server) return last.host
        }
        val host = search.find(server, via, atHome = true, TIMEOUT_MS, GRACE_MS).host
        known.value = Known(via.key, server, host, time.markNow())
        host
    }

    override fun forget() {
        known.value = null
    }

    private companion object {
        /** Столько эфир без бондинга ждёт в худшем случае, в чужом Wi-Fi. Дома ответ приходит за десятки миллисекунд. */
        const val TIMEOUT_MS = 600L
        const val GRACE_MS = 200L

        /** iPhone не говорит, что Wi-Fi уже другой, если адрес выдали такой же, поэтому подтверждение живёт недолго. */
        val PRESENT_TTL = 15.seconds
        val ABSENT_TTL = 30.seconds
    }
}
