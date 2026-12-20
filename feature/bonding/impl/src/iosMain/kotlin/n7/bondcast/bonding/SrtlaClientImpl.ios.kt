package n7.bondcast.bonding

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import n7.bondcast.bonding.io.IosLinkIoLoop
import n7.bondcast.home.HomeSearch
import n7.srtla.protocol.GroupId
import n7.srtla.scheduler.SrtlaScheduler
import kotlin.concurrent.Volatile

/**
 * @param cellularWaker держать сотовую связь, пока идёт бондинг; null — не трогать.
 * @param homeSearch чем искать сервер по домашнему адресу; null — только внешний.
 */
public fun srtlaClient(cellularWaker: CellularWaker? = null, homeSearch: HomeSearch? = null): SrtlaClient {
    val impl: SrtlaClient = SrtlaClientImpl(homeSearch)
    val woken = cellularWaker?.let { SrtlaClientWithCellularWake(impl, it) } ?: impl
    return SrtlaClientWithLogging(SrtlaClientWithMutex(woken))
}

/** Бондинг на iOS: тот же шедулер из domain, io — на BSD-сокетах ([IosLinkIoLoop]). */
internal class SrtlaClientImpl(private val homeSearch: HomeSearch?) : SrtlaClient {

    private var loop: IosLinkIoLoop? = null

    // снимки старого цикла, долетевшие после stop/нового start, не должны затирать текущие
    @Volatile
    private var startEpoch = 0

    private val _links = MutableStateFlow<List<LinkInfo>>(emptyList())
    override val links: StateFlow<List<LinkInfo>> = _links.asStateFlow()
    override val traffic = SessionTraffic()

    // getaddrinfo и ожидание io-потока блокируют — не на главном потоке
    override suspend fun start(target: SrtlaTarget): Int = withContext(Dispatchers.IO) {
        loop?.let { runCatching { it.stop() } }
        loop = null
        val epoch = ++startEpoch
        val scheduler = SrtlaScheduler(GroupId.random())
        val newLoop = IosLinkIoLoop(
            target = target,
            scheduler = scheduler,
            homeSearch = homeSearch,
            traffic = traffic,
            onLinksSnapshot = { snapshot -> if (epoch == startEpoch) _links.value = snapshot },
        )
        val port = newLoop.start()
        loop = newLoop
        port
    }

    override suspend fun stop(): Unit = withContext(Dispatchers.IO) {
        startEpoch++
        loop?.stop()
        loop = null
        _links.value = emptyList()
    }
}
