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
)

class InFlight(val atNanos: Long, val data: ByteArray)

private class Waiting(val atNanos: Long, val data: ByteArray, var left: Double)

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
    fun offer(data: ByteArray, length: Int, now: Long, sec: Double): Boolean {
        if (spec.dead(sec) || spec.broken(sec) || random.nextDouble() < spec.loss) return drop()
        if (!limited) {
            depart(data.copyOf(length), now)
            return true
        }
        val kbps = spec.kbps(sec)
        // замершая сеть (0 кбит/с) не теряет, а копит
        if (kbps > 0 && waitingBytes * 8 > spec.queueMs.toDouble() * kbps) return drop()
        waiting.add(Waiting(now, data.copyOf(length), length.toDouble()))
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
            depart(head.data, freeAt)
        }
    }

    private fun depart(data: ByteArray, at: Long) {
        // плавное блуждание вместо независимых бросков: у сотовой сети задержка ползёт, а не мигает
        jitter = (jitter + random.nextGaussian() * spec.jitterMs * JITTER_STEP).coerceIn(0.0, spec.jitterMs.toDouble())
        val out = maxOf(lastOut, at + ((spec.delayMs + jitter) * 1_000_000).toLong())
        lastOut = out
        queue.add(InFlight(out, data))
    }

    fun poll(now: Long, sec: Double): ByteArray? {
        serve(now, sec)
        val head = queue.peek() ?: return null
        if (head.atNanos > now) return null
        return queue.poll().data
    }

    private fun drop(): Boolean {
        dropped++
        return false
    }

    private companion object {
        const val JITTER_STEP = 0.08
    }
}
