package n7.bondcast.bonding.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import n7.bondcast.bonding.LinkInfo

/** Чем [HomeLinks] управляет: сокеты и проверки держит io-цикл платформы. */
internal interface HomeLinksPort<N : Any> {

    /** Открыть линк сети [network] на домашний адрес [home]; null — на внешний. Не вышло — null, попросят ещё раз. */
    fun open(network: N, home: String?): Int?

    fun close(linkId: Int)

    /** Линк в группе и отвечает. */
    fun isAlive(linkId: Int): Boolean

    /** Искать сервер по домашнему адресу через эту сеть; найдётся — [HomeLinks.onHome]. */
    fun search(network: N, afterMs: Long)
}

/**
 * Какими адресами каждая сеть ходит к серверу.
 *
 * Оба адреса ведут в одну группу, поэтому новый линк открываем до того, как закроем прежний, и эфир перехода не замечает.
 * Внешний открывается сразу, проверка домашнего идёт рядом и старт не задерживает. Сотовой домашний адрес не нужен.
 *
 * Звать только из io-потока. Сами сети — [N]: на Android это Network, на iOS — интерфейс с адресом.
 */
internal class HomeLinks<N : Any>(private val port: HomeLinksPort<N>) {

    private class Route(val mayBeHome: Boolean) {
        /** Номер сети для экрана и телеметрии: не меняется вместе с адресом. 0 — линков ещё не было. */
        var id = 0
        var outside: Int? = null
        var outsideTriedNanos = 0L
        var home: Int? = null
        var homeHost: String? = null
        var homeOpenedNanos = 0L

        /** С какого времени домашний линк отвечает; 0 — не отвечает. */
        var homeAliveNanos = 0L
        var homeSilentNanos = 0L
    }

    private val routes = LinkedHashMap<N, Route>()

    private val _online = MutableStateFlow(false)

    /** Хоть один линк любой сети отвечает. Нет — поиску домашнего адреса не до экономии, см. [HomeWatch]. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** @param mayBeHome Wi-Fi или кабель. */
    fun up(network: N, mayBeHome: Boolean, nowNanos: Long) {
        if (network in routes) return
        val route = Route(mayBeHome)
        routes[network] = route
        port.search(network, afterMs = 0)
        openOutside(network, route, nowNanos)
    }

    fun down(network: N) {
        val route = routes.remove(network) ?: return
        route.home?.let(port::close)
        route.outside?.let(port::close)
    }

    /** Внешний адрес стал известен позже, чем появилась сеть. */
    fun outsideReady(network: N, nowNanos: Long) {
        val route = routes[network] ?: return
        route.outsideTriedNanos = 0L
        if (route.homeAliveNanos == 0L) openOutside(network, route, nowNanos)
    }

    /** По адресу [host] через эту сеть отвечает наш сервер. */
    fun onHome(network: N, host: String, nowNanos: Long) {
        val route = routes[network] ?: return
        if (!route.mayBeHome) return
        route.home?.let { current ->
            if (route.homeHost == host || route.homeAliveNanos != 0L) return
            port.close(current)
        }
        route.home = port.open(network, host)
        route.homeHost = host
        route.homeOpenedNanos = nowNanos
        route.homeAliveNanos = 0L
        route.homeSilentNanos = 0L
        if (route.home == null) port.search(network, SEARCH_REFUSED_MS)
    }

    fun tick(nowNanos: Long) {
        _online.value = routes.values.any { route -> listOfNotNull(route.home, route.outside).any(port::isAlive) }
        for ((network, route) in routes) {
            if (route.home != null) reviewHome(network, route, nowNanos)
            if (route.homeAliveNanos == 0L) openOutside(network, route, nowNanos)
        }
    }

    private fun reviewHome(network: N, route: Route, nowNanos: Long) {
        val home = route.home ?: return
        if (port.isAlive(home)) {
            route.homeSilentNanos = 0L
            if (route.homeAliveNanos == 0L) route.homeAliveNanos = nowNanos
            // пара секунд на двоих: за них планировщик успевает измерить новый линк и перевести на него поток
            if (nowNanos - route.homeAliveNanos >= HANDOVER_NANOS) {
                route.outside?.let(port::close)
                route.outside = null
            }
            return
        }
        val worked = route.homeAliveNanos != 0L || route.homeSilentNanos != 0L
        route.homeAliveNanos = 0L
        if (worked && route.homeSilentNanos == 0L) route.homeSilentNanos = nowNanos
        val silentSince = if (worked) route.homeSilentNanos else route.homeOpenedNanos
        if (nowNanos - silentSince < (if (worked) GIVE_UP_NANOS else JOIN_NANOS)) return
        port.close(home)
        route.home = null
        route.homeHost = null
        route.homeSilentNanos = 0L
        val pause = when {
            worked -> SEARCH_LOST_MS
            // ответил на проверку, а бондинг не принимает: частить незачем, эфир идёт другим путём
            _online.value -> SEARCH_REFUSED_MS
            // другого пути нет, а домашний линк и так ждали JOIN_NANOS: сервер мог ожить в эту же секунду
            else -> 0L
        }
        port.search(network, pause)
    }

    private fun openOutside(network: N, route: Route, nowNanos: Long) {
        if (route.outside != null) return
        if (route.outsideTriedNanos != 0L && nowNanos - route.outsideTriedNanos < RETRY_NANOS) return
        route.outsideTriedNanos = nowNanos
        route.outside = port.open(network, null)
        if (route.outside != null) route.outsideTriedNanos = 0L
    }

    /**
     * Снимок по сетям, а не по сокетам. Пока открыты оба линка, для автобитрейта и экрана это по-прежнему одна сеть: иначе
     * переезд с адреса на адрес выглядел бы пропажей линка, и битрейт падал бы на пустом месте.
     */
    fun snapshot(describe: (linkId: Int) -> LinkInfo?): List<LinkInfo> = routes.values.mapNotNull { route ->
        val home = route.home?.let(describe)?.copy(home = true)
        val outside = route.outside?.let(describe)
        val face = home?.takeIf { route.homeAliveNanos != 0L } ?: outside ?: home ?: return@mapNotNull null
        if (route.id == 0) route.id = face.id
        val other = if (face === home) outside else home
        face.copy(
            id = route.id,
            sendRateKbps = face.sendRateKbps + (other?.sendRateKbps ?: 0),
            // счётчик: со сменой лица старое число выглядело бы новой бедой, и битрейт снизился бы зря
            held = face.held + (other?.held ?: 0),
        )
    }

    private companion object {
        const val HANDOVER_NANOS = 2_000_000_000L
        const val JOIN_NANOS = 3_000_000_000L
        const val GIVE_UP_NANOS = 6_000_000_000L
        const val RETRY_NANOS = 5_000_000_000L
        const val SEARCH_LOST_MS = 1_000L
        const val SEARCH_REFUSED_MS = 30_000L
    }
}
