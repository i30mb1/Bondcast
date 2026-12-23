package n7.bondcast.bonding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log
import kotlin.time.Duration.Companion.seconds

/**
 * Пока бондинг запущен, просит систему не гасить сотовые данные — см. [CellularWaker].
 *
 * Сорвавшееся соединение само не оживает, а без него эфир идёт на одном Wi-Fi и рвётся, едва стример выйдет из дома. Поэтому
 * поднимаем его снова, пока бондинг не остановят.
 */
internal class SrtlaClientWithCellularWake(
    private val delegate: SrtlaClient,
    private val waker: CellularWaker,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SrtlaClient {

    private var holding: Job? = null

    override val links: StateFlow<List<LinkInfo>> get() = delegate.links
    override val traffic: SessionTraffic get() = delegate.traffic

    override suspend fun start(target: SrtlaTarget): Int {
        holding?.cancel()
        // будим до старта: адрес у pdp_ip0 появляется не сразу, а цикл и так пересканирует интерфейсы
        holding = scope.launch { keepAwake(target.host, target.port) }
        return delegate.start(target)
    }

    override suspend fun newEntrance(): SrtlaEntrance? = delegate.newEntrance()

    override suspend fun stop() {
        try {
            delegate.stop()
        } finally {
            holding?.cancel()
            holding = null
        }
    }

    private suspend fun keepAwake(host: String, port: Int) {
        while (true) {
            val reason = try {
                waker.hold(host, port)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.toString()
            }
            Log.w(TAG, "сотовая сорвалась: $reason; повтор через $RETRY")
            delay(RETRY)
        }
    }

    internal companion object {
        private const val TAG = "CellularWake"
        val RETRY = 3.seconds
    }
}
