package n7.srtla.stand

import java.util.ArrayDeque
import java.util.Random

/** Свойства одного линка. Скорость и «смерть» зависят от времени от начала прогона. */
class LinkSpec(
    val name: String,
    /** Задержка в одну сторону. */
    val delayMs: Int,
    /** Добавка к задержке гуляет от 0 до этого значения. */
    val jitterMs: Int = 0,
    val loss: Double = 0.0,
    /** Глубина очереди в сети: что не влезло — теряется, как в перегруженной вышке. */
    val queueMs: Int = 600,
    val kbps: (sec: Double) -> Int = { 100_000 },
    /** Линк молчит в обе стороны, но сокет продолжает принимать пакеты. */
    val dead: (sec: Double) -> Boolean = { false },
    /** Линк молчит, и сокет отдаёт ошибку на отправку — сеть пропала, а Android ещё не сказал. */
    val broken: (sec: Double) -> Boolean = { false },
    /** Пока линк мёртв, модем копит отправленное и, ожив, везёт старое первым, — так было на прогулке 19.12.2026. */
    val keepsQueue: Boolean = false,
)

/** @param tag чей это пакет: у линка, сменившего сокет, старые доезжают со старого адреса. */
class InFlight(val atNanos: Long, val data: ByteArray, val tag: Any?)

/** Одно направление линка: задержка, дрожание, потери, потолок скорости. Порядок внутри линка сохраняется. */
class EmulatedPipe(private val spec: LinkSpec, private val limited: Boolean, seed: Long) {
    private val random = Random(seed)
    private val queue = ArrayDeque<InFlight>()
    private var busyUntil = 0L
    private var lastOut = 0L
    private var jitter = 0.0

    var dropped = 0
        private set

    /** true — пакет поехал, false — сеть его потеряла. */
    fun offer(data: ByteArray, length: Int, now: Long, sec: Double, tag: Any? = null): Boolean {
        if (spec.dead(sec) && spec.keepsQueue) return hold(InFlight(0L, data.copyOf(length), tag), now, sec)
        if (spec.dead(sec) || spec.broken(sec) || random.nextDouble() < spec.loss) return drop()
        var out = now
        if (limited) {
            val start = maxOf(now, busyUntil)
            if (start - now > spec.queueMs * 1_000_000L) return drop()
            busyUntil = start + length * 8L * 1_000_000L / spec.kbps(sec)
            out = busyUntil
        }
        // плавное блуждание вместо независимых бросков: у сотовой сети задержка ползёт, а не мигает
        jitter = (jitter + random.nextGaussian() * spec.jitterMs * JITTER_STEP).coerceIn(0.0, spec.jitterMs.toDouble())
        out = maxOf(lastOut, out + ((spec.delayMs + jitter) * 1_000_000).toLong())
        lastOut = out
        queue.add(InFlight(out, data.copyOf(length), tag))
        return true
    }

    private fun hold(parcel: InFlight, now: Long, sec: Double): Boolean {
        var back = sec
        while (spec.dead(back) && back < sec + FOREVER_SEC) back += 0.05
        lastOut = maxOf(lastOut + FLUSH_GAP_NANOS, now + ((back - sec) * 1e9).toLong() + spec.delayMs * 1_000_000L)
        queue.add(InFlight(lastOut, parcel.data, parcel.tag))
        return true
    }

    fun poll(now: Long): InFlight? {
        val head = queue.peek() ?: return null
        return if (head.atNanos > now) null else queue.poll()
    }

    private fun drop(): Boolean {
        dropped++
        return false
    }

    private companion object {
        const val JITTER_STEP = 0.08
        const val FOREVER_SEC = 600

        /** Ожившая сотовая отдавала накопленное пачкой, по пакету в 10 мс. */
        const val FLUSH_GAP_NANOS = 10_000_000L
    }
}
