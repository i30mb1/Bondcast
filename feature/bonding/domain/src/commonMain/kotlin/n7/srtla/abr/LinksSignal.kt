package n7.srtla.abr

/** Линк глазами автобитрейта: отвечает ли он, сколько несёт, какая в нём накопилась очередь и не в запасе ли он. */
public data class LinkLoad(val id: Int, val alive: Boolean, val kbps: Int, val queueMs: Int = 0, val spare: Boolean = false)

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

    /**
     * Очередь в линках, взвешенная по потоку: занят один медленный на 5 % — это ещё не перегрузка. Запасной с хвостом от прошлой
     * заминки не в счёт, пока рабочий свободен, а сам он везёт крохи: 22.12.2026 очередь в 15 с на 2 % потока вчетверо уронила битрейт.
     */
    public var queueMs: Int = 0
        private set

    /** Один линк забит, а другой отвечает быстро. Сколько тот везёт, ещё не видно: поток на него только переходит. */
    public var freeLink: Boolean = false
        private set

    /** Звать на каждый замер, пять раз в секунду. */
    public fun update(links: List<LinkLoad>) {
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
        freeLink = links.count { it.alive } > 1 && links.any { it.alive && it.queueMs < FREE_QUEUE_MS }
        // сколько везут рабочие без очереди. Заметная доля у запасного — он только что нёс поток, и его очередь настоящая
        val free = links.sumOf { if (it.alive && !it.spare && it.queueMs < FREE_QUEUE_MS) it.kbps.toLong() else 0L }
        val alive = links.filter { it.alive && it.kbps > 0 && !(it.spare && it.kbps < free * SPARE_SHARE) }
        val flow = alive.sumOf { it.kbps.toLong() }
        queueMs = if (flow == 0L) 0 else (alive.sumOf { it.kbps.toLong() * it.queueMs } / flow).toInt()
    }

    private companion object {
        const val FREE_QUEUE_MS = 100
        const val CARRIED_DECAY = 0.9
        const val SPARE_SHARE = 0.1
    }
}
