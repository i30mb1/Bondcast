package n7.srtla

import n7.srtla.protocol.GroupId
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import kotlin.random.Random

/** Сеть для проверки регистрации. Время — мс от начала. */
internal class TestNet(
    val transport: Transport,
    /** Задержка в одну сторону. */
    val delayMs: (Int) -> Int,
    val dead: (Int) -> Boolean = { false },
    /** Мёртвая сеть не теряет отправленное, а копит и, ожив, везёт по пакету в 10 мс — как модем на прогулке. */
    val keepsQueue: Boolean = false,
) {
    constructor(transport: Transport, delayMs: Int) : this(transport, { delayMs })
}

private class Parcel(val atMs: Int, val address: Int, val data: ByteArray)

/**
 * Настоящий планировщик против сервера, который регистрирует линки по правилам irlserver/srtla, — вплоть до
 * адреса, занятого лишней группой. Вместо libsrt и SRS — рукопожатие в два круга с повтором раз в 250 мс.
 */
internal class RegistrationStand(private val nets: List<TestNet>, private val handshakeMs: Int = 10_000) : SchedulerActionSink {
    private class Conn(val address: Int, var heardMs: Int)
    private class Group(val id: ByteArray, val createdMs: Int, var lastAddress: Int) {
        val conns = ArrayList<Conn>()
        var sawData = false
    }

    private val scheduler = SrtlaScheduler(GroupId.random(Random(7)))
    private val up = nets.map { ArrayDeque<Parcel>() }
    private val down = nets.map { ArrayDeque<Parcel>() }
    private val sockets = IntArray(nets.size) { it }
    private var nextSocket = nets.size
    private val groups = ArrayList<Group>()

    var nowMs = 0
        private set
    private val nanos get() = 1_000_000_000_000L + nowMs * 1_000_000L

    /** Когда соединение установилось; попытка — с начала или с последнего [redial]. */
    var liveAtMs = -1
        private set
    private var dialedMs = 0
    private var attempt = 0
    private var phase = 1
    private var cookie = 0
    private var handshakeSentMs = -1_000

    var groupsMade = 0
        private set
    var refusals = 0
        private set
    var noGroupAnswers = 0
        private set
    val isEstablished get() = scheduler.isEstablished
    fun isActive(link: Int) = scheduler.isActive(link)

    init {
        nets.forEachIndexed { id, net -> scheduler.onEvent(SchedulerEvent.LinkUp(id, net.transport), nanos, this) }
    }

    fun redial() {
        liveAtMs = -1
        dialedMs = nowMs
        attempt++
        phase = 1
        handshakeSentMs = -1_000
    }

    /** Сервер отказал в соединении: закрыл его и, не предупредив, удалил группу. */
    fun refuse() {
        groups.clear()
        // соединение новое, данных по нему ещё не подтверждали
        val hello = handshake(attempt, 1, 0)
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(hello, hello.size), nanos, this)
        val bye = ByteArray(PacketType.SRT_MIN_LEN).also { TestPackets.putU16(it, 0, PacketType.SRT_SHUTDOWN) }
        scheduler.onEvent(SchedulerEvent.LinkPacket(0, bye, bye.size), nanos, this)
    }

    fun runUntil(ms: Int) {
        while (nowMs < ms) step()
    }

    /** Крутит время, пока не установится соединение; возвращает, сколько ждали. */
    fun untilLive(limitMs: Int = 60_000): Int {
        val from = nowMs
        while (liveAtMs < 0) {
            check(nowMs - from < limitMs) { "эфира нет и через $limitMs мс" }
            step()
        }
        return liveAtMs - from
    }

    private fun step() {
        nowMs++
        for (id in nets.indices) {
            while ((up[id].firstOrNull()?.atMs ?: Int.MAX_VALUE) <= nowMs) up[id].removeFirst().let { onServer(id, it.address, it.data) }
            while ((down[id].firstOrNull()?.atMs ?: Int.MAX_VALUE) <= nowMs) {
                val parcel = down[id].removeFirst()
                // ответы на прежний сокет слушать некому
                if (parcel.address == sockets[id]) scheduler.onEvent(SchedulerEvent.LinkPacket(id, parcel.data, parcel.data.size), nanos, this)
            }
        }
        if (liveAtMs < 0 && nowMs - dialedMs >= handshakeMs) redial()
        if (liveAtMs < 0 && nowMs - handshakeSentMs >= 250) shake()
        if (nowMs % 200 == 0) scheduler.onEvent(SchedulerEvent.Tick(nanos), nanos, this)
        if (nowMs % 3_000 == 0) cleanup()
    }

    private fun shake() {
        handshakeSentMs = nowMs
        val data = handshake(attempt, phase, cookie)
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(data, data.size), nanos, this)
    }

    private fun handshake(attempt: Int, phase: Int, cookie: Int) = ByteArray(64).also {
        TestPackets.putU16(it, 0, PacketType.SRT_HANDSHAKE)
        it[4] = attempt.toByte()
        it[5] = phase.toByte()
        it[6] = cookie.toByte()
        TestPackets.putU32(it, 36, if (phase == 1) 1 else -1)
    }

    private fun travel(queue: ArrayDeque<Parcel>, net: TestNet, address: Int, data: ByteArray) {
        var leaves = nowMs
        if (net.dead(nowMs)) {
            if (!net.keepsQueue) return
            while (net.dead(leaves)) leaves += 10
            queue.lastOrNull()?.let { leaves = maxOf(leaves, it.atMs - net.delayMs(leaves) + 10) }
        }
        val at = maxOf(leaves + net.delayMs(leaves), queue.lastOrNull()?.atMs ?: 0)
        queue.addLast(Parcel(at, address, data))
    }

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        travel(up[linkId], nets[linkId], sockets[linkId], data.copyOf(length))
        return true
    }

    override fun reopenLink(linkId: Int): Boolean {
        sockets[linkId] = nextSocket++
        return true
    }

    override fun sendToLocal(data: ByteArray, length: Int) {
        if (liveAtMs >= 0 || data[4] != attempt.toByte() || data[5].toInt() != phase) return
        if (phase == 2) {
            liveAtMs = nowMs
        } else {
            phase = 2
            cookie = data[6].toInt()
            shake()
        }
    }

    private fun byAddress(address: Int): Pair<Group, Conn?>? {
        for (group in groups) {
            group.conns.firstOrNull { it.address == address }?.let { return group to it }
            if (group.lastAddress == address) return group to null
        }
        return null
    }

    private fun onServer(net: Int, address: Int, data: ByteArray) {
        fun reply(answer: ByteArray) = travel(down[net], nets[net], address, answer)
        val id = { data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN) }
        when (SrtInspector.srtType(data, data.size)) {
            PacketType.SRTLA_REG1 -> {
                if (byAddress(address) != null) {
                    refusals++
                    return reply(TestPackets.regErr())
                }
                val made = TestPackets.receiverId(id()).also { it[PacketType.SRTLA_ID_LEN - 1] = (++groupsMade).toByte() }
                groups += Group(made, nowMs, address)
                reply(TestPackets.reg2(made))
            }

            PacketType.SRTLA_REG2 -> {
                val wanted = id()
                val group = groups.firstOrNull { it.id.contentEquals(wanted) }
                if (group == null) {
                    noGroupAnswers++
                    return reply(TestPackets.regNgp())
                }
                val known = byAddress(address)
                if (known != null && known.first !== group) {
                    refusals++
                    return reply(TestPackets.regErr())
                }
                if (known?.second == null) group.conns += Conn(address, nowMs)
                group.lastAddress = address
                reply(TestPackets.reg3())
            }

            else -> {
                val (group, conn) = byAddress(address) ?: return
                if (conn == null) return
                conn.heardMs = nowMs
                if (data.size < PacketType.SRT_MIN_LEN) return reply(data)
                group.sawData = true
                group.lastAddress = address
                val made = group.id.last()
                // куку сервер выдаёт на адрес, а он у каждой группы свой
                if (data[5].toInt() == 2 && data[6] != made) return
                reply(data.copyOf().also { it[6] = made })
            }
        }
    }

    private fun cleanup() {
        for (group in groups) group.conns.removeAll { nowMs - it.heardMs > 15_000 }
        groups.removeAll { it.conns.isEmpty() && nowMs - it.createdMs > if (it.sawData) 30_000 else 5_000 }
    }
}
