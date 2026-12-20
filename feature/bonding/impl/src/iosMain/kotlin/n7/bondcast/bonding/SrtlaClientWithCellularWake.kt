package n7.bondcast.bonding

import kotlinx.coroutines.flow.StateFlow

/** Пока бондинг запущен, просит iOS не гасить сотовые данные — см. [CellularWaker]. */
internal class SrtlaClientWithCellularWake(
    private val delegate: SrtlaClient,
    private val waker: CellularWaker,
) : SrtlaClient {

    override val links: StateFlow<List<LinkInfo>> get() = delegate.links
    override val traffic: SessionTraffic get() = delegate.traffic

    override suspend fun start(target: SrtlaTarget): Int {
        // будим до старта: адрес у pdp_ip0 появляется не сразу, а цикл и так пересканирует интерфейсы
        runCatching { waker.start(target.host, target.port) }
        return delegate.start(target)
    }

    override suspend fun newEntrance(): SrtlaEntrance? = delegate.newEntrance()

    override suspend fun stop() {
        try {
            delegate.stop()
        } finally {
            runCatching { waker.stop() }
        }
    }
}
