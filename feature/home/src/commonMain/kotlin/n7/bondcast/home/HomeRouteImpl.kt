package n7.bondcast.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Старт ждёт ответа недолго, но сама проверка на этом не кончается: телефон бывает занят запуском камеры, и ответ приходит
 * чуть позже. Если бы он пропадал, каждая попытка начинала бы с нуля, опаздывала так же и уходила на внешний адрес, который
 * из дома может не открываться. А так опоздавший ответ достаётся следующей попытке.
 *
 * @param network главная сеть телефона; null — домашней она быть не может (сотовая или сети нет).
 */
internal class HomeRouteImpl(
    private val search: HomeSearch,
    private val network: () -> HomeNetwork?,
    private val time: TimeSource = TimeSource.Monotonic,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : HomeRoute {

    private class Known(val key: Any, val server: HomeServer, val host: String?, val at: TimeMark)

    private class Asking(val key: Any, val server: HomeServer, val host: Deferred<String?>)

    private val known = MutableStateFlow<Known?>(null)
    private var asking: Asking? = null

    // эфир и данные о нём спрашивают одновременно — проверка одна на всех
    private val lock = Mutex()

    override suspend fun hostFor(server: HomeServer): String? = lock.withLock {
        val via = network() ?: return null
        known.value?.let { last ->
            val fresh = last.at.elapsedNow() < if (last.host == null) ABSENT_TTL else PRESENT_TTL
            if (fresh && last.key == via.key && last.server == server) return last.host
        }
        val current = asking?.takeIf { it.key == via.key && it.server == server && it.host.isActive } ?: ask(via, server)
        withTimeoutOrNull(START_WAITS_MS) { current.host.await() }
    }

    private fun ask(via: HomeNetwork, server: HomeServer): Asking {
        asking?.host?.cancel()
        val host = scope.async {
            search.find(server, via, atHome = true, TIMEOUT_MS, GRACE_MS).host
                .also { known.value = Known(via.key, server, it, time.markNow()) }
        }
        return Asking(via.key, server, host).also { asking = it }
    }

    override fun failed(host: String?) = known.update { last -> last?.takeIf { it.host != host } }

    override fun forget() {
        known.value = null
    }

    private companion object {
        /** Столько эфир без бондинга ждёт в худшем случае, в чужом Wi-Fi. Дома ответ приходит за десятки миллисекунд. */
        const val START_WAITS_MS = 600L
        const val TIMEOUT_MS = 3_000L
        const val GRACE_MS = 200L

        /** iPhone не говорит, что Wi-Fi уже другой, если адрес выдали такой же, поэтому подтверждение живёт недолго. */
        val PRESENT_TTL = 15.seconds
        val ABSENT_TTL = 30.seconds
    }
}
