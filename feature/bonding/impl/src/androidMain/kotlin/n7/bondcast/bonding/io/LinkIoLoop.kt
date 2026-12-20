package n7.bondcast.bonding.io

import android.net.Network
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.SrtlaEntrance
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.bonding.net.HomeLinks
import n7.bondcast.bonding.net.HomeLinksPort
import n7.bondcast.bonding.net.HomeWatch
import n7.bondcast.bonding.net.NetworkProvider
import n7.bondcast.home.AndroidHomeNetwork
import n7.bondcast.home.HomeSearch
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private sealed interface NetworkEvent {
    val network: Network

    class Available(override val network: Network, val transport: Transport) : NetworkEvent

    /** Внешний адрес сервера глазами этой сети. */
    class Resolved(override val network: Network, val address: InetAddress) : NetworkEvent
    class Home(override val network: Network, val host: String) : NetworkEvent
    class Lost(override val network: Network) : NetworkEvent
}

private class Uplink(val transport: Transport, var outside: InetAddress? = null)

internal class LinkIoLoop(
    private val target: SrtlaTarget,
    private val scheduler: SrtlaScheduler,
    private val provider: NetworkProvider,
    private val clock: () -> Long = { System.nanoTime() },
    /** null — домашний адрес не ищем. */
    homeSearch: HomeSearch? = null,
    private val traffic: SessionTraffic = SessionTraffic(),
    private val onLinksSnapshot: (List<LinkInfo>) -> Unit = {},
) : SchedulerActionSink,
    HomeLinksPort<Network> {
    private val selector: Selector = Selector.open()
    private var local: DatagramChannel = openLocalEntrance(InetAddress.getByName("127.0.0.1"))

    // открытый, но ещё не подхваченный io-потоком вход; пакеты до этого ждут в сокете
    private val nextLocal = AtomicReference<DatagramChannel?>()

    /** Куда подключаться SRT: последний открытый вход. */
    @Volatile
    private var entrance = local.entrance()
    private val links = LinkedHashMap<Int, BondingLink>()
    private val uplinks = HashMap<Network, Uplink>()
    private val homeLinks = HomeLinks(this)
    private val homeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val homeWatch = target.home?.let { server ->
        homeSearch?.let { search -> HomeWatch<Network>(homeScope, server, search, homeLinks.online) { network, host -> post(NetworkEvent.Home(network, host)) } }
    }
    private val pendingEvents = ConcurrentLinkedQueue<NetworkEvent>()
    private val closed = AtomicBoolean(false)
    private val scratch = ByteArray(PacketType.MTU + 512)

    // единый direct-буфер отправки: sink пишет прямо в сокет без ByteBuffer.wrap на каждый пакет.
    // io-поток однопоточный, put/flip/write синхронны — можно переиспользовать между действиями
    private val sendBuf = ByteBuffer.allocateDirect(PacketType.MTU + 512)
    private var nextLinkId = 1
    private var thread: Thread? = null
    private var lastSummaryNanos = 0L

    @Volatile
    private var running = false
    private var callerAddress: SocketAddress? = null

    /** Внешний адрес сервера, каким его видит сеть по умолчанию. null — имя не узналось, но дома эфир пойдёт и без него. */
    private var remote: InetAddress? = null

    fun start(): Int {
        try {
            remote = runCatching { InetAddress.getByName(target.host) }.getOrElse { if (homeWatch == null) throw it else null }
            local.register(selector, SelectionKey.OP_READ)

            running = true
            val addresses = ServerAddress(target.host, remote)
            provider.start(
                onAvailable = { network, transport ->
                    // домашнему адресу внешний не нужен: линк на него не ждёт, пока узнают имя
                    post(NetworkEvent.Available(network, transport))
                    addresses.resolve(network) { address -> post(NetworkEvent.Resolved(network, address)) }
                },
                onLost = { network -> post(NetworkEvent.Lost(network)) },
            )

            thread = Thread({ loop() }, "srtla-io").apply {
                isDaemon = true
                start()
            }
            return entrance.port
        } catch (t: Throwable) {
            running = false
            runCatching { provider.stop() }
            closeQuietly()
            throw t
        }
    }

    private fun post(event: NetworkEvent) {
        pendingEvents.add(event)
        runCatching { selector.wakeup() }
    }

    /** Открывает вход на новом адресе, прежний закроет io-поток. Не открылся — остаёмся на прежнем. */
    fun newEntrance(): SrtlaEntrance {
        val channel = try {
            openLocalEntrance(nextLoopback())
        } catch (t: Throwable) {
            Log.w(TAG, "новый локальный вход не открылся, остаёмся на ${entrance.host}", t)
            return entrance
        }
        entrance = channel.entrance()
        nextLocal.getAndSet(channel)?.let { unused -> runCatching { unused.close() } }
        runCatching { selector.wakeup() }
        return entrance
    }

    private fun switchLocal() {
        val channel = nextLocal.getAndSet(null) ?: return
        channel.register(selector, SelectionKey.OP_READ)
        runCatching { local.close() }
        local = channel
        callerAddress = null
    }

    fun stop() {
        running = false
        runCatching { provider.stop() }
        runCatching { selector.wakeup() }
        // ждём завершения io-потока (закрытие Selector/каналов идёт в нём) — иначе при stop→start
        // старый Selector и local-канал кратко живут рядом с новым. stop зовётся на Dispatchers.IO
        runCatching { thread?.join(JOIN_TIMEOUT_MS) }
    }

    private fun loop() {
        val buf = ByteBuffer.allocateDirect(PacketType.MTU + 512)
        var lastTickNanos = clock()
        while (running) {
            selector.select(TICK_MS)
            if (!running) break
            val now = clock()
            drainNetworkEvents(now)
            switchLocal()
            val keys = selector.selectedKeys()
            val iterator = keys.iterator()
            while (iterator.hasNext()) {
                val key = iterator.next()
                iterator.remove()
                if (!key.isValid || !key.isReadable) continue
                if (key.channel() === local) readLocal(buf, now) else readLink(key, buf, now)
            }
            if (now - lastTickNanos >= TICK_NANOS) {
                scheduler.onEvent(SchedulerEvent.Tick(now), now, this)
                homeLinks.tick(now)
                lastTickNanos = now
                // на каждом тике: по очереди и зависанию линков автобитрейт снижает поток
                publishSnapshot(now)
                if (now - lastSummaryNanos >= SUMMARY_NANOS) {
                    logSummary()
                    lastSummaryNanos = now
                }
            }
        }
        closeQuietly()
    }

    private fun drainNetworkEvents(now: Long) {
        while (true) {
            val event = pendingEvents.poll() ?: break
            val network = event.network
            when (event) {
                is NetworkEvent.Available -> if (uplinks.putIfAbsent(network, Uplink(event.transport)) == null) {
                    homeLinks.up(network, mayBeHome = event.transport != Transport.CELLULAR, now)
                }
                is NetworkEvent.Resolved -> uplinks[network]?.let {
                    it.outside = event.address
                    homeLinks.outsideReady(network, now)
                }
                is NetworkEvent.Home -> homeLinks.onHome(network, event.host, now)
                is NetworkEvent.Lost -> {
                    homeWatch?.stop(network)
                    homeLinks.down(network)
                    uplinks.remove(network)
                }
            }
            publishSnapshot(now)
        }
    }

    override fun search(network: Network, afterMs: Long) {
        val transport = uplinks[network]?.transport ?: return
        homeWatch?.start(network, AndroidHomeNetwork(network), mayBeHome = transport != Transport.CELLULAR, afterMs)
    }

    override fun isAlive(linkId: Int): Boolean = scheduler.isAlive(linkId, clock())

    override fun open(network: Network, home: String?): Int? {
        val uplink = uplinks[network] ?: return null
        val dest = if (home == null) {
            InetSocketAddress(uplink.outside ?: return null, target.port)
        } else {
            InetSocketAddress(InetAddress.getByName(home), requireNotNull(target.home).homePort)
        }
        return try {
            val channel = openChannel(network, dest)
            val key = channel.register(selector, SelectionKey.OP_READ)
            val id = nextLinkId++
            val link = BondingLink(id, network, uplink.transport, channel, key, traffic.counter(uplink.transport))
            key.attach(link)
            links[id] = link
            Log.i(TAG, "link #$id up: ${uplink.transport} → ${channel.remoteAddress}${if (home != null) " (домашний адрес)" else ""}")
            val now = clock()
            scheduler.onEvent(SchedulerEvent.LinkUp(id, uplink.transport), now, this)
            id
        } catch (t: Throwable) {
            Log.w(TAG, "линк ${uplink.transport} → $dest не открылся: $t")
            null
        }
    }

    override fun close(linkId: Int) {
        val link = links.remove(linkId) ?: return
        Log.i(TAG, "link #$linkId down: ${link.transport} → ${link.channel.remoteAddressOrNull()}")
        scheduler.onEvent(SchedulerEvent.LinkDown(linkId), clock(), this)
        runCatching { link.key.cancel() }
        runCatching { link.channel.close() }
    }

    private fun DatagramChannel.remoteAddressOrNull() = runCatching { remoteAddress }.getOrNull()

    private fun openChannel(network: Network, dest: SocketAddress): DatagramChannel {
        val channel = DatagramChannel.open()
        try {
            channel.configureBlocking(false)
            network.bindSocket(channel.socket())
            channel.connect(dest)
            return channel
        } catch (t: Throwable) {
            runCatching { channel.close() }
            throw t
        }
    }

    override fun reopenLink(linkId: Int): Boolean {
        val link = links[linkId] ?: return false
        return try {
            val channel = openChannel(link.network, link.channel.remoteAddress)
            link.replaceSocket(channel, channel.register(selector, SelectionKey.OP_READ))
            Log.i(TAG, "link #$linkId ${link.transport}: новый сокет — прежний адрес сервер числит за другой группой")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "reopenLink failed on #$linkId ${link.transport}: $t")
            false
        }
    }

    private fun readLocal(buf: ByteBuffer, now: Long) {
        try {
            // пачкой, а не по одному на пробуждение; предел — чтобы не заморить чтение ACK с линков
            repeat(LOCAL_BATCH) {
                buf.clear()
                val src = local.receive(buf) ?: return
                if (callerAddress == null) Log.i(TAG, "локальный SRT-кейлер подключился: $src")
                callerAddress = src
                buf.flip()
                val n = buf.remaining()
                buf.get(scratch, 0, n)
                scheduler.onEvent(SchedulerEvent.LocalSrtPacket(scratch, n), now, this)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "readLocal failed", t)
        }
    }

    private fun readLink(key: SelectionKey, buf: ByteBuffer, now: Long) {
        val link = key.attachment() as? BondingLink ?: return
        try {
            buf.clear()
            val n = link.channel.read(buf)
            if (n <= 0) return
            buf.flip()
            val count = buf.remaining()
            buf.get(scratch, 0, count)
            logRegPacket("←", link, scratch, count)
            scheduler.onEvent(SchedulerEvent.LinkPacket(link.id, scratch, count), now, this)
        } catch (t: Throwable) {
            if (now - link.lastReadErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                link.lastReadErrorNanos = now
                Log.w(TAG, "readLink failed on #${link.id} ${link.transport}: $t")
            }
        }
    }

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        val link = links[linkId] ?: return false
        return try {
            logRegPacket("→", link, data, length)
            sendBuf.clear()
            sendBuf.put(data, 0, length)
            sendBuf.flip()
            val sent = link.channel.write(sendBuf)
            if (sent > 0) {
                link.onSent(sent)
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            // сломанный сокет отказывает на каждом пакете, сотни раз в секунду
            val now = clock()
            if (now - link.lastSendErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                link.lastSendErrorNanos = now
                Log.w(TAG, "sendOnLink failed on #${link.id} ${link.transport}: $t")
            }
            false
        }
    }

    override fun sendToLocal(data: ByteArray, length: Int) {
        val caller = callerAddress ?: return
        try {
            sendBuf.clear()
            sendBuf.put(data, 0, length)
            sendBuf.flip()
            local.send(sendBuf, caller)
        } catch (t: Throwable) {
            Log.w(TAG, "sendToLocal failed", t)
        }
    }

    /** Только io-поток. */
    private fun publishSnapshot(now: Long) = onLinksSnapshot(homeLinks.snapshot { id -> links[id]?.let { describe(it, now) } })

    /** Раз в секунду заодно пересчитывает скорость линка. */
    private fun describe(link: BondingLink, now: Long): LinkInfo {
        val elapsed = now - link.lastRateNanos
        if (elapsed >= RATE_NANOS) {
            if (link.lastRateNanos != 0L) {
                link.sendRateKbps = ((link.bytesSent - link.lastRateBytes) * 8_000_000L / elapsed).toInt()
            }
            link.lastRateBytes = link.bytesSent
            link.lastRateNanos = now
        }
        val reg = scheduler.regOf(link.id) ?: RegState.NONE
        if (reg != link.lastLoggedReg) {
            Log.i(TAG, "link #${link.id} ${link.transport}: ${link.lastLoggedReg} → $reg")
            link.lastLoggedReg = reg
        }
        val spare = scheduler.isSpare(link.id)
        if (spare != link.lastLoggedSpare) {
            Log.i(TAG, "link #${link.id} ${link.transport}: ${if (spare) "в запас" else "в работу"}, очередь ${scheduler.queueMsOf(link.id, now)} мс")
            link.lastLoggedSpare = spare
        }
        return LinkInfo(
            id = link.id,
            transport = link.transport,
            reg = reg,
            alive = scheduler.isAlive(link.id, now),
            sendRateKbps = link.sendRateKbps,
            queueMs = scheduler.queueMsOf(link.id, now),
            inFlight = scheduler.inFlightOf(link.id),
            window = scheduler.windowOf(link.id),
            spare = spare,
        )
    }

    /** Однострочная сводка для диагностики по логам. */
    private fun logSummary() {
        val linksSummary = links.values.joinToString(" | ") { link ->
            "#${link.id} ${link.transport} ${scheduler.regOf(link.id)} ${link.sendRateKbps}kbps${if (scheduler.isSpare(link.id)) " запас" else ""}"
        }.ifEmpty { "нет линков" }
        Log.i(
            TAG,
            "сводка: target=$remote:${target.port} group=${if (scheduler.isEstablished) "est" else "PENDING"} " +
                "caller=${if (callerAddress != null) "да" else "НЕТ"} :: $linksSummary",
        )
    }

    /** Логирует только регистрационные srtla-пакеты (REG1..REG_NAK), не данные и не keepalive. */
    private fun logRegPacket(direction: String, link: BondingLink, data: ByteArray, len: Int) {
        val name = when (SrtInspector.srtType(data, len)) {
            PacketType.SRTLA_REG1 -> "REG1"
            PacketType.SRTLA_REG2 -> "REG2"
            PacketType.SRTLA_REG3 -> "REG3"
            PacketType.SRTLA_REG_ERR -> "REG_ERR"
            PacketType.SRTLA_REG_NGP -> "REG_NGP"
            PacketType.SRTLA_REG_NAK -> "REG_NAK"
            else -> return
        }
        Log.i(TAG, "$direction link #${link.id} ${link.transport}: $name")
    }

    private fun closeQuietly() {
        if (!closed.compareAndSet(false, true)) return
        homeScope.cancel()
        for (link in links.values) runCatching { link.channel.close() }
        links.clear()
        uplinks.clear()
        runCatching { local.close() }
        nextLocal.getAndSet(null)?.let { unused -> runCatching { unused.close() } }
        runCatching { selector.close() }
        onLinksSnapshot(emptyList())
    }

    private fun DatagramChannel.entrance(): SrtlaEntrance {
        val address = localAddress as InetSocketAddress
        return SrtlaEntrance(requireNotNull(address.address.hostAddress), address.port)
    }

    private companion object {
        const val TAG = "SrtlaIo"
        const val TICK_MS = 200L
        const val LOCAL_BATCH = 64
        const val JOIN_TIMEOUT_MS = 500L
        const val TICK_NANOS = 200_000_000L
        const val RATE_NANOS = 1_000_000_000L
        const val SUMMARY_NANOS = 5_000_000_000L
        const val ERROR_LOG_THROTTLE_NANOS = 2_000_000_000L
    }
}
