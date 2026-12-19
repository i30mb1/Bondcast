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
    fun offer(data: ByteArray, length: Int, now: Long, sec: Double): Boolean {
        if (spec.dead(sec) || spec.broken(sec) || random.nextDouble() < spec.loss) return drop()
        var out = now
        if (limited) {
            val start = maxOf(now, busyUntil)
            if (start - now > spec.queueMs * 1_000_000L) return drop()
            busyUntil = servedAt(start, length * 8.0, now, sec)
            out = busyUntil
        }
        // плавное блуждание вместо независимых бросков: у сотовой сети задержка ползёт, а не мигает
        jitter = (jitter + random.nextGaussian() * spec.jitterMs * JITTER_STEP).coerceIn(0.0, spec.jitterMs.toDouble())
        out = maxOf(lastOut, out + ((spec.delayMs + jitter) * 1_000_000).toLong())
        lastOut = out
        queue.add(InFlight(out, data.copyOf(length)))
        return true
    }

    /**
     * Когда сеть увезёт пакет, начав в [start]. Скорость берём на каждый момент, а не одну на весь пакет: иначе
     * накопившаяся очередь ехала бы с той скоростью, при которой в неё встали, а замершая сеть — никогда.
     */
    private fun servedAt(start: Long, bits: Double, now: Long, sec: Double): Long {
        var at = start
        var left = bits
        while (true) {
            val kbps = spec.kbps(sec + (at - now) / 1e9)
            val perStep = kbps * STEP_NANOS / 1e6
            if (left <= perStep) return at + (left / kbps * 1e6).toLong()
            left -= perStep
            at += STEP_NANOS
        }
    }

    fun poll(now: Long): ByteArray? {
        val head = queue.peek() ?: return null
        if (head.atNanos > now) return null
        return queue.poll().data
    }

    private fun drop(): Boolean {
        dropped++
        return false
    }

    private companion object {
        const val STEP_NANOS = 1_000_000L
        const val JITTER_STEP = 0.08
    }
}
