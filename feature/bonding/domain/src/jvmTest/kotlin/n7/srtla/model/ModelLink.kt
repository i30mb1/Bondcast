package n7.srtla.model

import java.util.ArrayDeque
import kotlin.random.Random

/** Одна сеть модели. Время — в секундах от начала прогона, данные идут с первой. */
internal class LinkSpec(
    val name: String,
    val delayMs: Int,
    val jitterMs: Int = 0,
    val loss: Double = 0.0,
    /** Сколько секунд очереди держит сеть, прежде чем терять. На телефоне видели 12. */
    val queueMs: Int = 8_000,
    val kbps: (Double) -> Double,
    /** Сеть молчит и теряет всё в обе стороны, а сокет пакеты принимает. */
    val dead: (Double) -> Boolean = { false },
)

/** Направление сети: очередь с настоящей скоростью обслуживания, задержка, дрожание, потери. Порядок сохраняется. */
internal class ModelPipe(private val spec: LinkSpec, private val limited: Boolean, private val random: Random) {
    private class Item(val data: ByteArray, var bytes: Double, val arriveAt: Double = 0.0, val offeredAt: Double = 0.0)

    private val waiting = ArrayDeque<Item>()
    private val flying = ArrayDeque<Item>()
    private var waitingBytes = 0.0
    private var lastArrive = 0.0

    /** Сколько ждал в очереди последний отданный пакет. */
    var lastWaitMs = 0.0
        private set

    fun offer(data: ByteArray, length: Int, nowMs: Double) {
        val sec = nowMs / 1000
        if (spec.dead(sec) || random.nextDouble() < spec.loss) return
        if (limited && waitingBytes > spec.queueMs * maxOf(spec.kbps(sec), QUEUE_AT_LEAST_KBPS) / 8) return
        waiting.add(Item(data.copyOf(length), length.toDouble(), offeredAt = nowMs))
        waitingBytes += length
    }

    /** Одна миллисекунда работы сети; отдаёт всё, что успело доехать. */
    fun step(nowMs: Double, deliver: (ByteArray) -> Unit) {
        val kbps = spec.kbps(nowMs / 1000)
        // замершая сеть не везёт в обе стороны
        var budget = if (limited) kbps / 8 else if (kbps < 1) 0.0 else Double.MAX_VALUE
        while (budget > 0) {
            val head = waiting.peek() ?: break
            val served = minOf(budget, head.bytes)
            head.bytes -= served
            waitingBytes -= served
            budget -= served
            if (head.bytes > 0) break
            waiting.poll()
            if (spec.dead(nowMs / 1000)) continue
            lastArrive = maxOf(lastArrive, nowMs + spec.delayMs + random.nextDouble() * spec.jitterMs)
            flying.add(Item(head.data, 0.0, lastArrive, head.offeredAt))
        }
        while (true) {
            val head = flying.peek() ?: break
            if (head.arriveAt > nowMs) break
            flying.poll()
            lastWaitMs = nowMs - head.offeredAt - spec.delayMs
            deliver(head.data)
        }
    }

    private companion object {
        const val QUEUE_AT_LEAST_KBPS = 300.0
    }
}
