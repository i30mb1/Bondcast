package n7.srtla.abr

/** Линк глазами автобитрейта: отвечает ли он, сколько несёт, какая в нём очередь и сколько пакетов из-за неё придержано. */
public data class LinkLoad(val id: Int, val alive: Boolean, val kbps: Int, val queueMs: Int = 0, val held: Int = 0)

/**
 * Что линки говорят о перегрузке. RTT соединения при бондинге слеп: служебный пакет уходит по самому
 * свободному линку и не видит очереди в загруженном. А когда линк пропадает, RTT просто замирает.
 */
public class LinksSignal {
    private var previous: List<LinkLoad> = emptyList()

    /** Недавний максимум скорости линка: к моменту, когда зависание замечено, свежий замер уже занижен. */
    private val carried = HashMap<Int, Double>()

    /** Доля потока, пропавшая вместе с линком с прошлого вызова. */
    public var lostShare: Double = 0.0
        private set

    /** Очередь в линках, взвешенная по потоку: занят один медленный на 5 % — это ещё не перегрузка. */
    public var queueMs: Int = 0
        private set

    /** Сколько пакетов придержано с начала эфира. Линк уходит вместе со своим счётчиком, а эта сумма не убывает. */
    public var heldTotal: Int = 0
        private set

    /** Звать на каждый замер, пять раз в секунду. */
    public fun update(links: List<LinkLoad>) {
        for (link in links) heldTotal += (link.held - (previous.find { it.id == link.id }?.held ?: 0)).coerceAtLeast(0)
        val before = previous.filter { it.alive }
        previous = links
        val total = before.sumOf { carried[it.id] ?: 0.0 }
        val lost = before.sumOf { old ->
            if (links.any { it.id == old.id && it.alive }) 0.0 else carried[old.id] ?: 0.0
        }
        lostShare = if (total <= 0.0 || links.none { it.alive }) 0.0 else lost / total

        carried.keys.retainAll(links.filter { it.alive }.mapTo(HashSet()) { it.id })
        for (link in links) {
            if (link.alive) carried[link.id] = maxOf(link.kbps.toDouble(), (carried[link.id] ?: 0.0) * CARRIED_DECAY)
        }
        val alive = links.filter { it.alive && it.kbps > 0 }
        val flow = alive.sumOf { it.kbps.toLong() }
        queueMs = if (flow == 0L) 0 else (alive.sumOf { it.kbps.toLong() * it.queueMs } / flow).toInt()
    }

    private companion object {
        const val CARRIED_DECAY = 0.9
    }
}
