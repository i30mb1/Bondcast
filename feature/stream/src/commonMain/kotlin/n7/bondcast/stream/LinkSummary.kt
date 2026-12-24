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
    /** Сколько процентов эфира несёт сейчас. */
    val percent: Int,
    val bytes: Long,
)

/** Что показать в окне «Связь». */
internal data class LinkSummary(val rows: List<NetworkRow>) {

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
    val percents = percents(speeds)
    return LinkSummary(
        NETWORK_ORDER.mapNotNull { network ->
            val bytes = traffic[network] ?: 0
            if (network !in states && bytes == 0L) return@mapNotNull null
            NetworkRow(network, states[network], speeds.getValue(network), percents.getValue(network), bytes)
        },
    )
}

/**
 * Кому какой кусок общей полосы. В эфире — кто сколько несёт сейчас, после — кто сколько унёс. Нет в ответе — сеть эфира не несёт.
 * Делить ещё нечего (эфир только начался) — работающим поровну.
 */
internal fun networkShares(rows: List<NetworkRow>, onAir: Boolean): Map<Transport, Int> {
    if (!onAir) {
        // килобайты: сами байты за долгий эфир на сто не умножить без переполнения
        val carried = rows.filter { it.bytes > 0 }.associate { it.network to (it.bytes / 1_000).toInt().coerceAtLeast(1) }
        return if (carried.isEmpty()) emptyMap() else percents(carried)
    }
    val works = rows.filter { it.state == NetworkState.WORKS }
    if (works.sumOf { it.percent } == 0) return works.associate { it.network to 100 / works.size }
    return works.associate { it.network to it.percent }
}

/** Доли в процентах. Остаток округления — самой быстрой: иначе человек сложит сам, и у него не выйдет сто. */
private fun percents(speeds: Map<Transport, Int>): Map<Transport, Int> {
    val total = speeds.values.sumOf { it.toLong() }
    if (total == 0L) return speeds.mapValues { 0 }
    val whole = speeds.mapValues { (_, speed) -> (speed * 100L / total).toInt() }
    val fastest = speeds.maxBy { it.value }.key
    return whole + (fastest to whole.getValue(fastest) + 100 - whole.values.sum())
}
