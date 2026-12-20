package n7.bondcast.stream

import n7.bondcast.bonding.LinkInfo
import n7.srtla.scheduler.Transport

/** Одна сеть в окне «Связь». */
internal data class NetworkRow(
    val network: Transport,
    /** null — сети в эфире уже нет, но за этот эфир она что-то унесла. */
    val state: NetworkState?,
    /** Десятые доли Мбит/с. */
    val tenths: Int,
    /** Какую часть эфира несёт сейчас, 0..1. */
    val share: Float,
    val bytes: Long,
)

/** Что показать в окне «Связь». */
internal data class LinkSummary(val rows: List<NetworkRow>) {

    /** Сумма того, что написано в строках, а не отдельный замер: иначе человек сложит сам, и у него не сойдётся. */
    val tenths: Int get() = rows.sumOf { it.tenths }

    /** Сколько сетей несёт эфир прямо сейчас. */
    val carrying: Int get() = rows.count { it.tenths > 0 }
}

/** Порядок строк постоянный: прыгающие местами сети не прочесть. */
internal val NETWORK_ORDER = listOf(Transport.WIFI, Transport.ETHERNET, Transport.CELLULAR, Transport.RELAY, Transport.UNKNOWN)

internal fun linkSummary(
    links: List<LinkInfo>,
    states: Map<Transport, NetworkState>,
    traffic: Map<Transport, Long>,
): LinkSummary {
    val speeds = NETWORK_ORDER.associateWith { network ->
        // запасная и молчащая сеть шлёт только служебное: эфира в этом нет, и скоростью это не назвать
        if (states[network] != NetworkState.WORKS) 0 else (links.filter { it.transport == network }.sumOf { it.sendRateKbps } + 50) / 100
    }
    val total = speeds.values.sum().coerceAtLeast(1)
    return LinkSummary(
        NETWORK_ORDER.mapNotNull { network ->
            val bytes = traffic[network] ?: 0
            if (network !in states && bytes == 0L) return@mapNotNull null
            val speed = speeds.getValue(network)
            NetworkRow(network, states[network], speed, speed.toFloat() / total, bytes)
        },
    )
}
