package n7.srtla

import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import n7.srtla.scheduler.WindowParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Один линк, который везёт строго [kbps] и копит очередь без дна, как сотовая. */
class LateGateTest {
    private val scheduler = SrtlaScheduler(ByteArray(PacketType.SRTLA_ID_LEN) { it.toByte() }, WindowParams())
    private var kbps = 8_000.0
    private var nowMs = 0.0
    private val nanos get() = (nowMs * 1e6).toLong() + 1_000_000_000L
    private val queue = ArrayDeque<ByteArray>()
    private val inAir = ArrayDeque<Pair<Double, ByteArray>>()
    private var credit = 0.0
    private val batch = ArrayList<Int>()
    private var seq = 0
    private var sentFull = 0
    private var sentShort = 0

    private val sink = object : SchedulerActionSink {
        override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
            queue.add(data.copyOf(length))
            if (SrtInspector.srtDataSeqnum(data, length) >= 0) if (length > 900) sentFull++ else sentShort++
            return true
        }

        override fun sendToLocal(data: ByteArray, length: Int) = Unit
    }

    private fun queueMs() = queue.sumOf { it.size } * 8 / kbps

    private fun send(size: Int, ageMs: Int = 0, socket: Int = 7, clockMs: Double = nowMs) {
        val packet = TestPackets.srtData(seq++, size)
        TestPackets.putU32(packet, 8, ((clockMs - ageMs) * 1000).toLong().toInt())
        TestPackets.putU32(packet, 12, socket)
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(packet, size), nanos, sink)
    }

    /** По миллисекунде: сеть увозит своё, ответ приходит ещё через 50 мс. */
    private fun run(ms: Int, each: (ms: Int) -> Unit = {}) = repeat(ms) {
        nowMs += 1.0
        credit = if (queue.isEmpty()) 0.0 else credit + kbps / 8
        while (queue.isNotEmpty() && credit >= queue.first().size) {
            val data = queue.removeFirst()
            credit -= data.size
            answer(data)?.let { inAir.add(nowMs + 50 to it) }
        }
        while (inAir.isNotEmpty() && inAir.first().first <= nowMs) {
            val data = inAir.removeFirst().second
            scheduler.onEvent(SchedulerEvent.LinkPacket(0, data, data.size), nanos, sink)
        }
        if (it % 200 == 0) scheduler.onEvent(SchedulerEvent.Tick(nanos), nanos, sink)
        each(it)
    }

    private fun answer(data: ByteArray): ByteArray? = when (SrtInspector.srtType(data, data.size)) {
        PacketType.SRTLA_REG1 -> TestPackets.reg2(data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN))
        PacketType.SRTLA_REG2 -> TestPackets.reg3()
        PacketType.SRTLA_KEEPALIVE -> data
        else -> {
            batch.add(SrtInspector.srtDataSeqnum(data, data.size))
            if (batch.size < 10) null else TestPackets.srtlaAck(*batch.toIntArray()).also { batch.clear() }
        }
    }

    private fun start() {
        scheduler.onEvent(SchedulerEvent.LinkUp(0, Transport.CELLULAR), nanos, sink)
        run(500)
        run(2_000) { if (it % 8 == 0) send(1_332) }
        assertEquals(0, scheduler.heldOf(0))
    }

    @Test
    fun `очередь не растёт без конца`() {
        start()
        kbps = 300.0
        var worst = 0.0
        var sum = 0.0
        run(30_000) {
            if (it % 8 == 0) send(1_332)
            worst = maxOf(worst, queueMs())
            sum += queueMs()
        }
        // отдаём впятеро больше, чем сеть везёт, и битрейт никто не снижает: раньше за это время копилось две минуты.
        // Совсем без очереди не выйдет: после разгрузки линку снова верим, пока не увидим, что он не справляется
        assertTrue(worst < 8_000, "$worst")
        assertTrue(sum / 30_000 < 3_000, "${sum / 30_000}")
        assertTrue(scheduler.heldOf(0) > 1_000)
    }

    @Test
    fun `звук проходит когда видео уже ждёт`() {
        start()
        kbps = 900.0
        run(15_000) { if (it % 8 == 0) send(1_332) }
        val (full, short) = sentFull to sentShort
        run(10_000) {
            if (it % 8 == 0) send(1_332)
            if (it % 21 == 0) send(580)
        }
        assertTrue(sentShort - short > 10_000 / 21 * 0.85, "звука ${sentShort - short}")
        assertTrue(sentFull - full < 10_000 / 8 * 0.6, "видео ${sentFull - full}")
    }

    @Test
    fun `короткое замирание пропускаем целиком`() {
        start()
        kbps = 0.001
        run(1_000) { if (it % 8 == 0) send(1_332) }
        assertEquals(0, scheduler.heldOf(0))
    }

    @Test
    fun `сеть ожила и видео снова идёт`() {
        start()
        kbps = 100.0
        run(5_000) { if (it % 8 == 0) send(1_332) }
        kbps = 8_000.0
        run(3_000)
        val held = scheduler.heldOf(0)
        run(2_000) { if (it % 8 == 0) send(1_332) }
        assertEquals(held, scheduler.heldOf(0))
    }

    @Test
    fun `новое соединение начинает часы заново`() {
        start()
        // у нового сокета метки с нуля: по старым часам его пакеты были бы старше на весь эфир
        run(1_000) { if (it % 8 == 0) send(1_332, socket = 8, clockMs = it.toDouble() + 1) }
        assertEquals(0, scheduler.heldOf(0))
    }

    @Test
    fun `залежавшийся в буфере пакет не отправляем`() {
        start()
        send(1_332, ageMs = 1_400)
        assertEquals(1, scheduler.heldOf(0))
    }

    @Test
    fun `служебные пакеты проходят всегда`() {
        start()
        kbps = 0.001
        run(4_000) { if (it % 8 == 0) send(1_332) }
        val before = queue.size
        val ack = TestPackets.srtAck(5)
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(ack, ack.size), nanos, sink)
        assertEquals(before + 1, queue.size)
    }
}
