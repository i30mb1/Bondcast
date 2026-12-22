package n7.srtla.model

import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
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
    /** Путь стал длиннее на столько мс: вышка или сервер дальше, а очереди нет. */
    val detourMs: (Double) -> Int = { 0 },
    /** После простоя столько байт проходит разом: сотовая короткую пачку отдаёт сразу, а долгий поток режет. */
    val burstBytes: Int = 0,
)

/** Направление сети: очередь с настоящей скоростью обслуживания, задержка, дрожание, потери. Порядок сохраняется. */
internal class ModelPipe(private val spec: LinkSpec, private val limited: Boolean, private val random: Random, private val overhead: Int = 0) {
    private class Item(val data: ByteArray, var bytes: Double, val arriveAt: Double = 0.0, val offeredAt: Double = 0.0)

    /**
     * Удача пакетов регистрации — отдельно: иначе лишний оклик в начале сдвигал бы всю последовательность, и
     * правка регистрации меняла бы числа, которые к ней отношения не имеют.
     */
    private val setupRandom = Random(SETUP_SEED)
    private val waiting = ArrayDeque<Item>()
    private val flying = ArrayDeque<Item>()
    private var waitingBytes = 0.0
    private var lastArrive = 0.0
    private var burst = spec.burstBytes.toDouble()

    /** Сколько ждал в очереди последний отданный пакет. */
    var lastWaitMs = 0.0
        private set

    fun offer(data: ByteArray, length: Int, nowMs: Double) {
        val sec = nowMs / 1000
        if (spec.dead(sec) || luck(data).nextDouble() < spec.loss) return
        if (limited && waitingBytes > spec.queueMs * maxOf(spec.kbps(sec), QUEUE_AT_LEAST_KBPS) / 8) return
        waiting.add(Item(data.copyOf(length), (length + overhead).toDouble(), offeredAt = nowMs))
        waitingBytes += length + overhead
    }

    private fun luck(data: ByteArray) =
        if (SrtInspector.srtType(data, data.size) in PacketType.SRTLA_REG1..PacketType.SRTLA_REG_NAK) setupRandom else random

    /** Одна миллисекунда работы сети; отдаёт всё, что успело доехать. */
    fun step(nowMs: Double, deliver: (ByteArray) -> Unit) {
        val kbps = spec.kbps(nowMs / 1000)
        // замершая сеть не везёт в обе стороны
        var budget = if (limited) kbps / 8 else if (kbps < 1) 0.0 else Double.MAX_VALUE
        if (limited && spec.burstBytes > 0 && kbps >= 1) {
            if (waiting.isEmpty()) burst = minOf(spec.burstBytes.toDouble(), burst + budget)
            val extra = minOf(burst, waitingBytes)
            burst -= extra
            budget += extra
        }
        while (budget > 0) {
            val head = waiting.peek() ?: break
            val served = minOf(budget, head.bytes)
            head.bytes -= served
            waitingBytes -= served
            budget -= served
            if (head.bytes > 0) break
            waiting.poll()
            if (spec.dead(nowMs / 1000)) continue
            lastArrive = maxOf(lastArrive, nowMs + spec.delayMs + spec.detourMs(nowMs / 1000) + luck(head.data).nextDouble() * spec.jitterMs)
            flying.add(Item(head.data, 0.0, lastArrive, head.offeredAt))
        }
        while (true) {
            val head = flying.peek() ?: break
            if (head.arriveAt > nowMs) break
            flying.poll()
            lastWaitMs = nowMs - head.offeredAt - spec.delayMs - spec.detourMs(nowMs / 1000)
            deliver(head.data)
        }
    }

    private companion object {
        const val SETUP_SEED = 19122026
        const val QUEUE_AT_LEAST_KBPS = 300.0
    }
}
