package n7.bondcast.bonding.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import n7.bondcast.home.HomeNetwork
import n7.bondcast.home.HomeSearch
import n7.bondcast.home.HomeServer
import kotlin.math.min

/**
 * Ищет сервер по домашнему адресу в каждой сети, пока не найдёт. Вернулись домой — найдёт сразу: новый Wi-Fi — это новый
 * поиск. Не нашёл — повторяет всё реже: на улице это один короткий запрос раз в полминуты.
 *
 * Но это пока эфир идёт другим путём. Не отвечает никто — большая пауза стоила бы человеку полминуты чёрного экрана после
 * того, как сервер ожил, поэтому пробуем каждые [URGENT_MS], а начатую паузу бросаем.
 *
 * Звать [start] и [stop] только из io-потока.
 *
 * @param online отвечает ли сервер хоть по какому-то линку, см. [HomeLinks.online].
 * @param onFound зовут из другого потока.
 */
internal class HomeWatch<N : Any>(
    private val scope: CoroutineScope,
    private val server: HomeServer,
    private val search: HomeSearch,
    private val online: StateFlow<Boolean>,
    private val onFound: (N, String) -> Unit,
) {
    private val jobs = HashMap<N, Job>()

    /** @param mayBeHome false — сотовая: только спросить у сервера, не сменился ли домашний адрес. */
    fun start(network: N, via: HomeNetwork, mayBeHome: Boolean, afterMs: Long) {
        jobs.remove(network)?.cancel()
        jobs[network] = scope.launch {
            rest(afterMs, urgent = launch { delay(URGENT_MS) })
            if (mayBeHome) find(network, via) else askNews(via)
        }
    }

    fun stop(network: N) {
        jobs.remove(network)?.cancel()
    }

    private suspend fun CoroutineScope.find(network: N, via: HomeNetwork) {
        var pause = FIRST_PAUSE_MS
        while (true) {
            // от начала попытки: в молчащей сети она сама длится TIMEOUT_MS
            val urgent = launch { delay(URGENT_MS) }
            val host = search.find(server, via, atHome = true, timeoutMs = TIMEOUT_MS).host
            if (host != null) return onFound(network, host)
            rest(pause, urgent)
            pause = min(pause * 2, MAX_PAUSE_MS)
        }
    }

    /**
     * Пауза; кончается раньше, если новый адрес принесла другая сеть или если не отвечает никто.
     *
     * @param urgent раньше его конца не торопимся даже без связи.
     */
    private suspend fun rest(ms: Long, urgent: Job) {
        merge(
            flow { emit(search.awaitNews(ms)) },
            flow {
                urgent.join()
                emit(online.first { !it })
            },
        ).first()
    }

    private suspend fun askNews(via: HomeNetwork) {
        repeat(NEWS_TRIES) {
            if (search.find(server, via, atHome = false, timeoutMs = NEWS_TIMEOUT_MS).answered) return
            delay(MAX_PAUSE_MS)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 2_000L
        const val URGENT_MS = 2_500L
        const val FIRST_PAUSE_MS = 1_000L
        const val MAX_PAUSE_MS = 30_000L
        const val NEWS_TIMEOUT_MS = 10_000L
        const val NEWS_TRIES = 3
    }
}
