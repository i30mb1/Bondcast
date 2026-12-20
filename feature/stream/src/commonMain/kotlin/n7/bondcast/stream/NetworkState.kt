package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Что сеть делает в эфире — словами, понятными без знания протокола. */
public enum class NetworkState {
    /** Несёт эфир. */
    WORKS,

    /** На подхвате: связь есть, а поток берёт, только когда остальные не справляются. */
    SPARE,

    CONNECTING,

    /** Сеть есть, а сервер через неё не отвечает: например, в кафе ещё не вошли на странице Wi-Fi. */
    SILENT,
}

public val NetworkState.connected: Boolean get() = this == NetworkState.WORKS || this == NetworkState.SPARE

/** Сводит линки к состояниям сетей. Короткую заминку работавшей сети не показывает. */
internal class NetworkStates {

    private class Seen(var state: NetworkState = NetworkState.CONNECTING, var downSince: Duration? = null)

    private val seen = mutableMapOf<Transport, Seen>()

    fun update(now: Duration, links: List<LinkInfo>): Map<Transport, NetworkState> {
        val byTransport = links.groupBy { it.transport }
        seen.keys.retainAll(byTransport.keys)
        for ((transport, own) in byTransport) {
            val network = seen.getOrPut(transport) { Seen() }
            val alive = own.filter { it.reg == RegState.ACTIVE && it.alive }
            if (alive.isNotEmpty()) {
                network.downSince = null
                network.state = if (alive.all { it.spare }) NetworkState.SPARE else NetworkState.WORKS
                continue
            }
            val down = now - (network.downSince ?: now.also { network.downSince = it })
            network.state = when {
                down >= SILENT_AFTER -> NetworkState.SILENT
                network.state.connected && down < HICCUP -> network.state
                network.state == NetworkState.SILENT -> NetworkState.SILENT
                else -> NetworkState.CONNECTING
            }
        }
        return seen.mapValues { it.value.state }
    }

    private companion object {
        val HICCUP = 3.seconds

        /** Регистрация на сервере занимает секунды: раньше винить сеть рано. */
        val SILENT_AFTER = 8.seconds
    }
}
