package n7.srtla.stand

import n7.srtla.abr.LinkLoad
import n7.srtla.protocol.GroupId
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import n7.srtla.scheduler.WindowParams
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector

/**
 * Стендовый двойник LinkIoLoop: планировщик настоящий, а вместо сетей телефона — [EmulatedPipe].
 * Повторяет его порядок работы (один поток, тик раз в 200 мс), чтобы мерить то же, что в приложении.
 */
class Bond(specs: List<LinkSpec>, private val server: InetSocketAddress, params: WindowParams = WindowParams.DEFAULT, private val trace: Boolean = false) : SchedulerActionSink {
    private class Link(val spec: LinkSpec, var channel: DatagramChannel, seed: Long) {
        val up = EmulatedPipe(spec, limited = true, seed)
        val down = EmulatedPipe(spec, limited = false, seed + 1)
        var dataSent = 0
        var dataLost = 0
        var rateBytes = 0
        var kbps = 0
        var spareTicks = 0
    }

    private val selector = Selector.open()
    private val local = DatagramChannel.open().apply {
        bind(InetSocketAddress("127.0.0.1", 0))
        configureBlocking(false)
        setOption(StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER)
        register(selector, SelectionKey.OP_READ)
    }
    private val links = specs.mapIndexed { i, spec ->
        Link(spec, openChannel(), SEED + i * 10L)
    }
    private fun openChannel() = DatagramChannel.open().apply {
        configureBlocking(false)
        connect(server)
        register(selector, SelectionKey.OP_READ)
    }

    private val scheduler = SrtlaScheduler(GroupId.random(), params)
    private val startNanos = System.nanoTime()
    private var ticks = 0
    private var caller: SocketAddress? = null
    private val scratch = ByteArray(2048)

    @Volatile
    private var running = true

    @Volatile
    var retransmitted = 0
        private set

    @Volatile
    var originals = 0
        private set

    /** Сколько пакетов с данными линки потеряли на самом деле — всё сверх этого переспрошено зря. */
    val reallyLost: Int get() = links.sumOf { it.dataLost }
    val localPort: Int get() = (local.localAddress as InetSocketAddress).port
    val established: Boolean get() = scheduler.isEstablished

    /** То же, что SrtlaClient.links в приложении. */
    @Volatile
    var loads: List<LinkLoad> = emptyList()
        private set

    private val thread = Thread(::loop, "bond").apply { isDaemon = true }

    fun start() = thread.start()

    fun stop() {
        running = false
        thread.join(1_000)
    }

    fun shares(): String {
        val total = links.sumOf { it.dataSent }.coerceAtLeast(1)
        return links.joinToString("/") { "${it.dataSent * 100 / total}%" }
    }

    /** Сколько времени линки были в запасе, %. */
    fun spares(): String = links.joinToString("/") { "${it.spareTicks * 100 / ticks.coerceAtLeast(1)}%" }

    /** Ход регистрации и рукопожатия по линкам. */
    private fun traceSetup(way: String, link: Int, data: ByteArray, length: Int) {
        if (!trace) return
        val type = SrtInspector.srtType(data, length)
        val name = SETUP_NAMES[type] ?: return
        println("T|%.2f|%s %s %s %s".format(sec(System.nanoTime()), links[link].spec.name, way, name, if (type == 0x8000) data[39].toString() else ""))
    }

    private fun sec(now: Long) = (now - startNanos) / 1e9

    private fun loop() {
        val buf = ByteBuffer.allocateDirect(2048)
        links.indices.forEach { scheduler.onEvent(SchedulerEvent.LinkUp(it, Transport.CELLULAR), System.nanoTime(), this) }
        var lastTick = System.nanoTime()
        var lastRate = lastTick
        while (running) {
            selector.select(1)
            selector.selectedKeys().clear()
            val now = System.nanoTime()
            while (true) {
                buf.clear()
                caller = local.receive(buf) ?: break
                buf.flip()
                val n = buf.remaining()
                buf.get(scratch, 0, n)
                if (SrtInspector.srtDataSeqnum(scratch, n) >= 0) {
                    if (SrtInspector.isRetransmit(scratch, n)) retransmitted++ else originals++
                }
                scheduler.onEvent(SchedulerEvent.LocalSrtPacket(scratch, n), now, this)
            }
            for ((id, link) in links.withIndex()) {
                while (true) {
                    buf.clear()
                    val n = runCatching { link.channel.read(buf) }.getOrDefault(0)
                    if (n <= 0) break
                    buf.flip()
                    buf.get(scratch, 0, n)
                    link.down.offer(scratch, n, now, sec(now), link.channel)
                }
                while (true) {
                    val parcel = link.up.poll(now, sec(now)) ?: break
                    runCatching { (parcel.tag as DatagramChannel).write(ByteBuffer.wrap(parcel.data)) }
                }
                while (true) {
                    val parcel = link.down.poll(now, sec(now)) ?: break
                    // ответы на прежний сокет слушать некому
                    if (parcel.tag !== link.channel) continue
                    val data = parcel.data
                    traceSetup("←", id, data, data.size)
                    scheduler.onEvent(SchedulerEvent.LinkPacket(id, data, data.size), now, this)
                }
            }
            if (now - lastTick >= TICK_NANOS) {
                scheduler.onEvent(SchedulerEvent.Tick(now), now, this)
                lastTick = now
                ticks++
                for ((id, link) in links.withIndex()) if (scheduler.isSpare(id)) link.spareTicks++
                if (now - lastRate >= RATE_NANOS) {
                    for (link in links) {
                        link.kbps = (link.rateBytes * 8_000_000L / (now - lastRate)).toInt()
                        link.rateBytes = 0
                    }
                    lastRate = now
                }
                loads = links.mapIndexed { id, link ->
                    LinkLoad(id, scheduler.isAlive(id, now), link.kbps, scheduler.queueMsOf(id, now), scheduler.isSpare(id))
                }
            }
        }
    }

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        val link = links[linkId]
        val now = System.nanoTime()
        if (link.spec.broken(sec(now))) return false
        link.rateBytes += length
        traceSetup("→", linkId, data, length)
        val delivered = link.up.offer(data, length, now, sec(now), link.channel)
        if (SrtInspector.srtDataSeqnum(data, length) >= 0) {
            link.dataSent++
            if (!delivered) link.dataLost++
        }
        // телефон о потере в сети не знает: сокет пакет принял
        return true
    }

    override fun reopenLink(linkId: Int): Boolean {
        // прежний не закрываем: с него ещё доедет то, что стояло в очереди модема
        links[linkId].channel.keyFor(selector)?.cancel()
        links[linkId].channel = openChannel()
        return true
    }

    override fun sendToLocal(data: ByteArray, length: Int) {
        caller?.let { local.send(ByteBuffer.wrap(data, 0, length), it) }
    }

    private companion object {
        val SETUP_NAMES = mapOf(
            0x9200 to "REG1", 0x9201 to "REG2", 0x9202 to "REG3", 0x9210 to "REG_ERR", 0x9211 to "REG_NGP",
            0x8000 to "рукопожатие", 0x8005 to "закрытие",
        )
        const val TICK_NANOS = 200_000_000L
        const val RATE_NANOS = 1_000_000_000L
        const val SOCKET_BUFFER = 4 * 1024 * 1024
        const val SEED = 20261219L
    }
}
