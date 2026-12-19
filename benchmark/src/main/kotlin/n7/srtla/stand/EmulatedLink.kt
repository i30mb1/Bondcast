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

private class Waiting(val atNanos: Long, val data: ByteArray, var left: Double, val tag: Any?)

/**
 * Одно направление линка: задержка, дрожание, потери, потолок скорости. Порядок внутри линка сохраняется.
 * Очередь едет с нынешней скоростью сети, а не с той, что была, когда пакет в неё встал: ожила сеть — разошлась и очередь.
 */
class EmulatedPipe(private val spec: LinkSpec, private val limited: Boolean, seed: Long) {
    private val random = Random(seed)
    private val queue = ArrayDeque<InFlight>()
    private val waiting = ArrayDeque<Waiting>()
    private var waitingBytes = 0.0
    private var freeAt = 0L
    private var lastOut = 0L
    private var jitter = 0.0

    var dropped = 0
        private set

    /** true — пакет поехал, false — сеть его потеряла. */
    fun offer(data: ByteArray, length: Int, now: Long, sec: Double, tag: Any? = null): Boolean {
        if (spec.dead(sec) && spec.keepsQueue) return hold(InFlight(0L, data.copyOf(length), tag), now, sec)
        if (spec.dead(sec) || spec.broken(sec) || random.nextDouble() < spec.loss) return drop()
        if (!limited) {
            depart(data.copyOf(length), now, tag)
            return true
        }
        val kbps = spec.kbps(sec)
        // замершая сеть (0 кбит/с) не теряет, а копит
        if (kbps > 0 && waitingBytes * 8 > spec.queueMs.toDouble() * kbps) return drop()
        waiting.add(Waiting(now, data.copyOf(length), length.toDouble(), tag))
        waitingBytes += length
        return true
    }

    private fun serve(now: Long, sec: Double) {
        val kbps = spec.kbps(sec)
        while (true) {
            val head = waiting.peek() ?: return
            val start = maxOf(freeAt, head.atNanos)
            val bytes = (now - start) * kbps / 8e6
            if (bytes < head.left) {
                head.left -= bytes
                waitingBytes -= bytes
                freeAt = now
                return
            }
            freeAt = start + (head.left * 8e6 / kbps).toLong()
            waitingBytes -= head.left
            waiting.poll()
            depart(head.data, freeAt, head.tag)
        }
    }

    private fun depart(data: ByteArray, at: Long, tag: Any?) {
        // плавное блуждание вместо независимых бросков: у сотовой сети задержка ползёт, а не мигает
        jitter = (jitter + random.nextGaussian() * spec.jitterMs * JITTER_STEP).coerceIn(0.0, spec.jitterMs.toDouble())
        val out = maxOf(lastOut, at + ((spec.delayMs + jitter) * 1_000_000).toLong())
        lastOut = out
        queue.add(InFlight(out, data, tag))
    }

    private fun hold(parcel: InFlight, now: Long, sec: Double): Boolean {
        var back = sec
        while (spec.dead(back) && back < sec + FOREVER_SEC) back += 0.05
        lastOut = maxOf(lastOut + FLUSH_GAP_NANOS, now + ((back - sec) * 1e9).toLong() + spec.delayMs * 1_000_000L)
        queue.add(InFlight(lastOut, parcel.data, parcel.tag))
        return true
    }

    fun poll(now: Long, sec: Double): InFlight? {
        serve(now, sec)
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
