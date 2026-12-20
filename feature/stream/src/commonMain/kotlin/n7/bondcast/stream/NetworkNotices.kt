package n7.bondcast.stream

import n7.srtla.scheduler.Transport
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Короткая записка о сетях: появляется сама и сама уходит. */
public sealed interface NetworkNotice {

    /** Какие сети держат эфир: в начале и когда посреди эфира добавилась новая. */
    public data class Working(val networks: Set<Transport>) : NetworkNotice

    /** Сети [network] больше нет, эфир держат [others]. */
    public data class Lost(val network: Transport, val others: Set<Transport>) : NetworkNotice

    public data class Back(val network: Transport, val others: Set<Transport>) : NetworkNotice

    /** Сеть подключена, но сервер через неё не отвечает. */
    public data class NoUse(val network: Transport, val others: Set<Transport>) : NetworkNotice
}

/**
 * Решает, когда о сетях стоит сказать.
 *
 * Помнит, что человеку уже известно о каждой сети, и говорит только о расхождении с этим. Поэтому заминка, которая успела
 * пройти, до экрана не доходит, а перемена, о которой промолчали из-за частых повторов, не теряется: не изменится —
 * расскажем, когда выйдет срок.
 *
 * Пока эфир оборван, молчит: там всё объясняет наклейка «Переподключение…» и карточка с причиной.
 */
internal class NetworkNotices {

    private enum class Known { CONNECTED, SILENT, GONE }

    private class Change(val to: Known, val since: Duration)

    private val told = mutableMapOf<Transport, Known>()
    private val changes = mutableMapOf<Transport, Change>()
    private val shownAt = mutableMapOf<Pair<Transport, Known>, Duration>()
    private var liveSince: Duration? = null
    private var introduced = false

    /** @return что показать сейчас; null — сказать нечего. */
    fun update(now: Duration, live: Boolean, states: Map<Transport, NetworkState>): NetworkNotice? {
        if (!live) {
            liveSince = null
            changes.clear()
            return null
        }
        val since = liveSince ?: now.also { liveSince = it }
        val connected = states.filterValues { it.connected }.keys
        // без бондинга линков нет, и о сетях сказать нечего; без работающей сети эфир вот-вот оборвётся, и скажет об этом он сам
        if (connected.isEmpty()) return null
        if (!introduced) return introduce(now - since, states, connected)
        return change(now, states, connected)
    }

    private fun introduce(live: Duration, states: Map<Transport, NetworkState>, connected: Set<Transport>): NetworkNotice? {
        val connecting = states.values.any { it == NetworkState.CONNECTING }
        if (live < INTRO_AFTER || connecting && live < INTRO_AT_LATEST) return null
        introduced = true
        for ((network, state) in states) known(state)?.let { told[network] = it }
        val silent = told.entries.firstOrNull { it.value == Known.SILENT }?.key ?: return NetworkNotice.Working(connected)
        return NetworkNotice.NoUse(silent, connected)
    }

    private fun change(now: Duration, states: Map<Transport, NetworkState>, connected: Set<Transport>): NetworkNotice? {
        val networks = told.keys + states.keys
        changes.keys.retainAll(networks)
        for (network in networks) {
            val state = states[network]
            val to = if (state == null) Known.GONE else known(state)
            // null — подключается: ещё неизвестно, чем кончится
            if (to == null || to == told[network]) {
                changes.remove(network)
                continue
            }
            val pending = changes[network]?.takeIf { it.to == to } ?: Change(to, now).also { changes[network] = it }
            if (now - pending.since < SETTLED) continue
            val before = shownAt[network to to]
            if (before != null && now - before < AGAIN) continue
            val others = connected - network
            // обо всём остальном говорим, только пока эфир держит кто-то ещё
            if (to != Known.CONNECTED && others.isEmpty()) continue
            val first = told[network] == null
            changes.remove(network)
            told[network] = to
            shownAt[network to to] = now
            return when (to) {
                Known.CONNECTED -> if (first) NetworkNotice.Working(connected) else NetworkNotice.Back(network, others)
                Known.SILENT -> NetworkNotice.NoUse(network, others)
                Known.GONE -> NetworkNotice.Lost(network, others)
            }
        }
        return null
    }

    private fun known(state: NetworkState): Known? = when (state) {
        NetworkState.WORKS, NetworkState.SPARE -> Known.CONNECTED
        NetworkState.SILENT -> Known.SILENT
        NetworkState.CONNECTING -> null
    }

    private companion object {
        val INTRO_AFTER = 4.seconds

        /** Дольше подключающуюся сеть не ждём: расскажем о ней отдельно. */
        val INTRO_AT_LATEST = 10.seconds
        val SETTLED = 5.seconds
        val AGAIN = 3.minutes
    }
}
