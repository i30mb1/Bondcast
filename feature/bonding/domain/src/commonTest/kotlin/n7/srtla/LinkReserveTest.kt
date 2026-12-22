package n7.srtla

import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkReserveTest {

    /** Сеть с заданными временем на пакет и задержкой. Сервер подтверждает каждый десятый, как настоящий. */
    private inner class Net(var packetMs: Double, private val delayMs: Int) {
        var dead = false
        var refuses = false

        /** Столько пакетов после простоя проходит разом, и только дальше начинается [packetMs]: так сотовая обманывает короткую пробу. */
        var burst = 0
        private var burstLeft = 0
        private var dataAt = 0.0

        /** Сколько пакетов ещё едет. */
        val waiting get() = queue.size
        val stream = ArrayList<Int>()
        val repeats = ArrayList<Int>()
        private val queue = ArrayDeque<Pair<Double, ByteArray>>()
        private var busyUntil = 0.0
        private val batch = ArrayList<Int>()

        fun offer(data: ByteArray) {
            if (dead) return
            val isData = SrtInspector.srtDataSeqnum(data, data.size) >= 0
            if (busyUntil <= nowMs && nowMs - dataAt > 200) burstLeft = burst
            if (isData) dataAt = nowMs
            busyUntil = maxOf(busyUntil, nowMs) + if (isData && --burstLeft < 0) packetMs else 0.0
            queue.add(busyUntil + delayMs to data)
        }

        fun answers(): List<ByteArray> = buildList {
            while (!dead && queue.isNotEmpty() && queue.first().first <= nowMs) {
                val data = queue.removeFirst().second
                val seq = SrtInspector.srtDataSeqnum(data, data.size)
                if (seq < 0) {
                    if (SrtInspector.srtType(data, data.size) == PacketType.SRTLA_KEEPALIVE) add(data)
                    continue
                }
                batch.add(seq)
                if (batch.size == 10) {
                    add(TestPackets.srtlaAck(*batch.toIntArray()))
                    batch.clear()
                }
            }
        }
    }

    private var nowMs = 1_000.0
    private val nanos get() = (nowMs * 1_000_000).toLong()
    private var scheduler = newScheduler()
    private val nets = LinkedHashMap<Int, Net>()
    private var seq = 0

    private val sink = object : SchedulerActionSink {
        override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
            val net = nets.getValue(linkId)
            if (net.refuses) return false
            val number = SrtInspector.srtDataSeqnum(data, length)
            if (number >= 0) (if (SrtInspector.isRetransmit(data, length)) net.repeats else net.stream).add(number)
            net.offer(data.copyOf(length))
            return true
        }

        override fun sendToLocal(data: ByteArray, length: Int) = Unit
    }

    private fun newScheduler() = SrtlaScheduler(ByteArray(PacketType.SRTLA_ID_LEN) { it.toByte() })

    private fun restart() {
        scheduler = newScheduler()
        nets.clear()
        seq = 0
    }

    private fun deliver(id: Int, data: ByteArray) = scheduler.onEvent(SchedulerEvent.LinkPacket(id, data, data.size), nanos, sink)

    private fun addLink(id: Int, packetMs: Double, delayMs: Int = 5): Net {
        val net = Net(packetMs, delayMs)
        nets[id] = net
        scheduler.onEvent(SchedulerEvent.LinkUp(id, Transport.CELLULAR), nanos, sink)
        if (!scheduler.isEstablished) deliver(id, TestPackets.reg2(TestPackets.receiverId(ByteArray(PacketType.SRTLA_ID_LEN) { it.toByte() })))
        deliver(id, TestPackets.reg3())
        return net
    }

    private fun send(repeat: Boolean = false) {
        val data = TestPackets.srtData(seq++)
        if (repeat) data[4] = 0x04
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(data, data.size), nanos, sink)
    }

    /** Эфир: пакет каждые [everyMs] мс. 4 — это около 2,6 Мбит/с, 1 — около 10. */
    private fun stream(seconds: Double, everyMs: Int = 4) {
        repeat((seconds * 1_000).toInt()) {
            nowMs += 1.0
            for ((id, net) in nets) for (answer in net.answers()) deliver(id, answer)
            if (it % everyMs == 0) send()
            if (it % 200 == 0) scheduler.onEvent(SchedulerEvent.Tick(nanos), nanos, sink)
            // общий SRT ACK
            if (it % 10 == 0) deliver(nets.keys.first(), TestPackets.srtAck(seq - 5))
        }
    }

    @Test
    fun `новая медленная сеть получает только копии`() {
        val wifi = addLink(1, packetMs = 0.1)
        val cell = addLink(2, packetMs = 200.0)
        stream(10.0)
        assertTrue(scheduler.isSpare(2))
        assertEquals(emptyList(), cell.stream)
        assertTrue(cell.repeats.size in 3..9, "проб ${cell.repeats.size}")
        assertTrue(wifi.stream.containsAll(cell.repeats))
    }

    @Test
    fun `рабочая сеть замедлилась ушла в запас и вернулась когда ожила`() {
        addLink(1, packetMs = 0.1)
        val cell = addLink(2, packetMs = 2.0)
        stream(5.0)
        assertFalse(scheduler.isSpare(2))
        assertTrue(cell.stream.size > 100)

        cell.packetMs = 200.0
        stream(3.0)
        assertTrue(scheduler.isSpare(2))
        val had = cell.stream.size
        stream(3.0)
        assertEquals(had, cell.stream.size)

        cell.packetMs = 2.0
        stream(90.0)
        assertFalse(scheduler.isSpare(2))
        assertTrue(cell.stream.size > had + 100)
    }

    /** Wi-Fi и запасная, которая уже поправилась, но очередной пробы ещё не было. */
    private fun withSpare(): List<Net> {
        val wifi = addLink(1, packetMs = 0.1)
        val cell = addLink(2, packetMs = 200.0)
        stream(6.0)
        cell.packetMs = 2.0
        stream(1.0)
        assertTrue(scheduler.isSpare(2))
        assertEquals(emptyList(), cell.stream)
        return listOf(wifi, cell)
    }

    @Test
    fun `главная замолчала — запасная работает через доли секунды`() {
        val (wifi, cell) = withSpare()
        wifi.dead = true
        stream(0.3)
        assertTrue(cell.stream.isNotEmpty())
        stream(0.7)
        val had = cell.stream.size
        stream(1.0)
        assertTrue(cell.stream.size - had >= 240, "из 250 пакетов по запасной ушло ${cell.stream.size - had}")
    }

    @Test
    fun `главная пропала — следующий же пакет идёт по запасной`() {
        val (_, cell) = withSpare()
        scheduler.onEvent(SchedulerEvent.LinkDown(1), nanos, sink)
        send()
        assertEquals(listOf(seq - 1), cell.stream)
    }

    @Test
    fun `сокет главной отказал — тот же пакет уходит по запасной`() {
        val (wifi, cell) = withSpare()
        wifi.refuses = true
        send()
        assertEquals(listOf(seq - 1), cell.stream)
    }

    /**
     * 22.12.2026, 13:38:28: было 262 пакета, сотовая везла их 16 секунд. Здесь короткая проба прошла вмиг, ответ на
     * длинную потерялся — и сеть осталась в запасе с оценкой «везёт мгновенно».
     */
    @Test
    fun `главная еле отвечает — в слабую запасную не сваливаем весь поток`() {
        val wifi = addLink(1, packetMs = 0.1)
        val cell = addLink(2, packetMs = 64.0, delayMs = 60)
        cell.burst = 8
        while (cell.repeats.size <= 3) stream(0.001, everyMs = 1)
        cell.dead = true
        stream(2.5, everyMs = 1)
        cell.dead = false
        stream(0.5, everyMs = 1)
        assertTrue(scheduler.isSpare(2))
        cell.stream.clear()

        wifi.packetMs = 6.0
        var most = 0
        repeat(20) {
            stream(0.05, everyMs = 1)
            most = maxOf(most, cell.waiting)
        }
        assertTrue(cell.stream.isNotEmpty() && most <= 160, "в запасной разом $most пакетов")
    }

    /** 22.12.2026, 13:36:22: Wi-Fi уже признан мёртвым, в сотовую ушло 224 пакета. */
    @Test
    fun `главная умерла — в слабую запасную не сваливаем весь поток`() {
        val wifi = addLink(1, packetMs = 0.1)
        val cell = addLink(2, packetMs = 64.0, delayMs = 60)
        cell.burst = 8
        stream(10.0, everyMs = 1)
        assertTrue(scheduler.isSpare(2))
        cell.stream.clear()

        wifi.dead = true
        stream(1.5, everyMs = 1)
        assertTrue(cell.stream.isNotEmpty() && cell.waiting <= 160, "в запасной разом ${cell.waiting} пакетов")
    }

    /** Осторожность — только для слабой: быстрая забирает поток так же скоро, как до разгона. */
    @Test
    fun `быстрая запасная берёт весь поток сразу`() {
        for (dies in listOf(true, false)) {
            restart()
            val wifi = addLink(1, packetMs = 0.1)
            val cell = addLink(2, packetMs = 200.0, delayMs = 60)
            stream(6.0, everyMs = 1)
            cell.packetMs = 0.8
            stream(1.0, everyMs = 1)
            assertTrue(scheduler.isSpare(2))
            if (dies) wifi.dead = true else wifi.packetMs = 6.0
            stream(0.5, everyMs = 1)
            val half = cell.stream.size
            stream(0.5, everyMs = 1)
            // без разгона было 137 и 637, а с живой главной 34 и 284 — столько же
            assertTrue(if (dies) half >= 130 && cell.stream.size >= 630 else half >= 30 && cell.stream.size >= 280, "$dies: $half ${cell.stream.size}")
        }
    }

    @Test
    fun `повтор идёт по самой быстрой сети`() {
        val fast = addLink(1, packetMs = 0.1)
        val slow = addLink(2, packetMs = 4.0)
        stream(5.0)
        assertFalse(scheduler.isSpare(2))
        assertTrue(slow.stream.size > 100)
        val copies = slow.repeats.size
        fast.repeats.clear()
        repeat(8) { send(repeat = true) }
        assertEquals(8, fast.repeats.size)
        assertEquals(copies, slow.repeats.size)
    }
}
