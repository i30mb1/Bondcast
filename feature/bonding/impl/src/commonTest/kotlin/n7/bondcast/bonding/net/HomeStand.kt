package n7.bondcast.bonding.net

import n7.srtla.protocol.GroupId
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import kotlin.random.Random

/** Путь от сети телефона до сервера по одному из адресов. Время — мс от начала. */
internal class TestPath(val delayMs: Int, val works: (Int) -> Boolean = { true })

/**
 * @param home путь по домашнему адресу; null — там никого.
 * @param checkMs за сколько приходит ответ проверки домашнего адреса.
 */
internal class TestUplink(
    val transport: Transport,
    val outside: TestPath,
    val home: TestPath? = null,
    val checkMs: Int = 20,
    val present: (Int) -> Boolean = { true },
)

/**
 * Настоящие планировщик и [HomeLinks] против сервера по правилам irlserver/srtla. Поток — 400 пакетов в секунду, потерянное
 * повторяется по просьбе сервера, как в SRT. Проверка домашнего адреса — задержка и ответ, сама она в модуле home.
 */
internal class HomeStand(private val uplinks: List<TestUplink>) : SchedulerActionSink, HomeLinksPort<Int> {
    private class Parcel(val atMs: Int, val socket: Int, val data: ByteArray)
    private class Socket(val link: Int, val network: Int, val home: Boolean) {
        val unacked = ArrayList<Int>()
        var member = false
    }

    private val scheduler = SrtlaScheduler(GroupId.random(Random(7)))
    val homeLinks = HomeLinks(this)
    private val sockets = ArrayList<Socket>()
    private val links = LinkedHashMap<Int, Int>()
    private val up = ArrayList<Parcel>()
    private val down = ArrayList<Parcel>()
    private val searches = HashMap<Int, Int>()
    private val present = HashSet<Int>()
    private var group: ByteArray? = null
    private var nextLink = 1

    private val sentAt = ArrayList<Int>()
    private val arrivedAt = ArrayList<Int>()

    var nowMs = 0
        private set
    private val nanos get() = 1_000_000_000_000L + nowMs * 1_000_000L

    /** Первый пакет видео, который принял сервер. */
    val liveAtMs get() = arrivedAt.filter { it >= 0 }.minOrNull() ?: -1

    /** Самое большое опоздание пакета из отправленных в этот отрезок: больше 1500 мс приёмник не ждёт. */
    fun worstDelay(from: Int, until: Int): Int =
        sentAt.indices.filter { sentAt[it] in from until until }.maxOf { if (arrivedAt[it] < 0) Int.MAX_VALUE else arrivedAt[it] - sentAt[it] }

    /** Какими адресами сейчас открыты линки сети. */
    fun addresses(network: Int): List<String> =
        links.values.map(sockets::get).filter { it.network == network }.map { if (it.home) "дом" else "улица" }

    fun snapshot() = homeLinks.snapshot { id ->
        links[id]?.let {
            n7.bondcast.bonding.LinkInfo(id, uplinks[sockets[it].network].transport, scheduler.regOf(id)!!, isAlive(id), 100, 0, 0, 0)
        }
    }

    fun runUntil(ms: Int) {
        while (nowMs < ms) step()
    }

    private fun step() {
        uplinks.forEachIndexed { network, uplink ->
            val here = uplink.present(nowMs)
            if (here && present.add(network)) homeLinks.up(network, uplink.transport != Transport.CELLULAR, nanos)
            if (!here && present.remove(network)) {
                searches -= network
                homeLinks.down(network)
            }
        }
        for ((network, at) in searches.toMap()) if (at <= nowMs) {
            val uplink = uplinks[network]
            if (uplink.transport != Transport.CELLULAR && uplink.home?.works?.invoke(nowMs) == true) {
                searches -= network
                homeLinks.onHome(network, "192.168.31.133", nanos)
            } else {
                searches[network] = nowMs + 1_000
            }
        }
        deliver(up) { onServer(it.socket, it.data) }
        deliver(down) { parcel ->
            val link = sockets[parcel.socket].link
            if (links[link] == parcel.socket) scheduler.onEvent(SchedulerEvent.LinkPacket(link, parcel.data, parcel.data.size), nanos, this)
        }
        if (scheduler.isEstablished && nowMs % 5 == 0) repeat(2) {
            sentAt += nowMs
            arrivedAt += -1
            sendData(sentAt.lastIndex, repeat = false)
        }
        if (nowMs % 50 == 0) repeatLost()
        if (nowMs % 200 == 0) {
            scheduler.onEvent(SchedulerEvent.Tick(nanos), nanos, this)
            homeLinks.tick(nanos)
        }
        nowMs++
    }

    private fun deliver(queue: ArrayList<Parcel>, onParcel: (Parcel) -> Unit) {
        val ready = queue.filter { it.atMs <= nowMs }
        queue.removeAll(ready.toSet())
        ready.forEach(onParcel)
    }

    private fun sendData(number: Int, repeat: Boolean) {
        val data = ByteArray(64)
        putU32(data, 0, number)
        if (repeat) data[4] = 0x04
        scheduler.onEvent(SchedulerEvent.LocalSrtPacket(data, data.size), nanos, this)
    }

    /** Пакет не подтвердили за 250 мс — libsrt шлёт его ещё раз. */
    private fun repeatLost() {
        for (number in sentAt.indices) {
            val age = nowMs - sentAt[number]
            if (arrivedAt[number] < 0 && age in 250..5_000 && age % 250 < 50) sendData(number, repeat = true)
        }
    }

    private fun path(socket: Socket) = uplinks[socket.network].let { if (socket.home) it.home else it.outside }

    private fun travel(queue: ArrayList<Parcel>, socket: Int, data: ByteArray) {
        val path = path(sockets[socket]) ?: return
        if (path.works(nowMs) && uplinks[sockets[socket].network].present(nowMs)) queue += Parcel(nowMs + path.delayMs, socket, data)
    }

    private fun onServer(number: Int, data: ByteArray) {
        val socket = sockets[number]
        fun reply(type: Int, fill: ByteArray = ByteArray(0)) = travel(down, number, ByteArray(2 + fill.size).also {
            putU16(it, 0, type)
            fill.copyInto(it, 2)
        })
        when (SrtInspector.srtType(data, data.size)) {
            PacketType.SRTLA_REG1 -> {
                val id = data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN)
                for (i in id.size / 2 until id.size) id[i] = 7
                group = id
                reply(PacketType.SRTLA_REG2, id)
            }
            PacketType.SRTLA_REG2 ->
                if (group?.contentEquals(data.copyOfRange(2, 2 + PacketType.SRTLA_ID_LEN)) == true) {
                    socket.member = true
                    reply(PacketType.SRTLA_REG3)
                } else {
                    reply(PacketType.SRTLA_REG_NGP)
                }
            PacketType.SRTLA_KEEPALIVE -> if (socket.member) travel(down, number, data)
            else -> {
                val packet = SrtInspector.srtDataSeqnum(data, data.size)
                if (packet < 0 || !socket.member) return
                if (arrivedAt[packet] < 0) arrivedAt[packet] = nowMs
                socket.unacked += packet
                if (socket.unacked.size == 10) {
                    reply(PacketType.SRTLA_ACK, ByteArray(42).also { socket.unacked.forEachIndexed { i, n -> putU32(it, 2 + i * 4, n) } })
                    socket.unacked.clear()
                }
            }
        }
    }

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        travel(up, links[linkId] ?: return false, data.copyOf(length))
        return true
    }

    override fun sendToLocal(data: ByteArray, length: Int) = Unit

    override fun open(network: Int, home: String?): Int {
        val link = nextLink++
        sockets += Socket(link, network, home != null)
        links[link] = sockets.lastIndex
        scheduler.onEvent(SchedulerEvent.LinkUp(link, uplinks[network].transport), nanos, this)
        return link
    }

    override fun close(linkId: Int) {
        links -= linkId
        scheduler.onEvent(SchedulerEvent.LinkDown(linkId), nanos, this)
    }

    override fun reopenLink(linkId: Int): Boolean {
        val old = sockets[links[linkId] ?: return false]
        sockets += Socket(linkId, old.network, old.home)
        links[linkId] = sockets.lastIndex
        return true
    }

    override fun isAlive(linkId: Int): Boolean = scheduler.isAlive(linkId, nanos)

    override fun search(network: Int, afterMs: Long) {
        searches[network] = nowMs + afterMs.toInt() + uplinks[network].checkMs
    }

    private fun putU16(buf: ByteArray, at: Int, value: Int) {
        buf[at] = (value ushr 8).toByte()
        buf[at + 1] = value.toByte()
    }

    private fun putU32(buf: ByteArray, at: Int, value: Int) {
        putU16(buf, at, value ushr 16)
        putU16(buf, at + 2, value)
    }
}
