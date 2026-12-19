@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.bonding.io

import kotlinx.cinterop.CArrayPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.get
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.pin
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.CloseableCoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.bonding.net.InterfaceEntry
import n7.bondcast.bonding.net.IpFamily
import n7.bondcast.bonding.net.LinkCandidate
import n7.bondcast.bonding.net.ResolvedAddress
import n7.bondcast.bonding.net.numericHost
import n7.bondcast.bonding.net.resolveServer
import n7.bondcast.bonding.net.scanInterfaces
import n7.bondcast.bonding.net.selectLinkCandidates
import n7.bondcast.logging.Log
import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.SchedulerActionSink
import n7.srtla.scheduler.SchedulerEvent
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.time.monotonicNanos
import platform.posix.EADDRNOTAVAIL
import platform.posix.EHOSTUNREACH
import platform.posix.EINTR
import platform.posix.ENETDOWN
import platform.posix.ENETUNREACH
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.errno
import platform.posix.if_nametoindex
import platform.posix.memcpy
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.sockaddr_in
import platform.posix.sockaddr_storage
import platform.posix.socklen_tVar
import kotlin.concurrent.Volatile

/**
 * io-цикл бондинга на iOS — то же, что LinkIoLoop на Android, но на BSD-сокетах:
 * один поток, poll() по локальному сокету, сокетам линков и пайпу пробуждения.
 *
 * Линки — по сокету на каждый пригодный интерфейс (сотовая `pdp_ip*`, Wi-Fi `en0`, проводной `en*`),
 * привязанному к нему через IP_BOUND_IF. Появление и пропажу интерфейсов цикл замечает сам,
 * опрашивая getifaddrs раз в секунду, — без колбэков Network.framework и их очередей.
 */
internal class IosLinkIoLoop(
    private val target: SrtlaTarget,
    private val scheduler: SrtlaScheduler,
    private val clock: () -> Long = { monotonicNanos() },
    private val scan: () -> List<InterfaceEntry> = ::scanInterfaces,
    private val onLinksSnapshot: (List<LinkInfo>) -> Unit = {},
) : SchedulerActionSink {
    private val links = LinkedHashMap<Int, UdpLink>()
    private val keyToId = HashMap<String, Int>()

    // когда не удалось поднять линк на интерфейсе — чтобы не долбить его и логи каждую секунду
    private val failedAt = HashMap<String, Long>()

    // общий буфер приёма, закреплён на всё время работы: recv пишет прямо в него, без аллокаций на пакет
    private val scratch = ByteArray(BUF_SIZE)
    private var scratchPin: Pinned<ByteArray>? = null

    // адрес SRT-кейлера (энкодера) на 127.0.0.1: recvfrom пишет во from, удачный приём копируется в caller
    private var fromAddr: sockaddr_storage? = null
    private var fromLen: socklen_tVar? = null
    private var callerAddr: sockaddr_storage? = null
    private var callerLen: socklen_tVar? = null
    private var hasCaller = false

    private var servers: List<ResolvedAddress> = emptyList()
    private var serverFamilies: Set<IpFamily> = emptySet()
    private var local: UdpSocket? = null
    private var wake: WakePipe? = null
    private var dispatcher: CloseableCoroutineDispatcher? = null
    private var job: Job? = null

    // набор poll: [0] — пайп пробуждения, [1] — локальный сокет, дальше линки в порядке pollLinks
    private var pollFds: CArrayPointer<pollfd>? = null
    private var pollCapacity = 0
    private val pollLinks = ArrayList<UdpLink>()
    private var pollDirty = true

    private var nextLinkId = 1
    private var lastSummaryNanos = 0L
    private var lastScanNanos = 0L
    private var rescanRequested = true
    private var lastLoopErrorNanos = 0L
    private var lastLocalErrorNanos = 0L
    private var closed = false

    @Volatile
    private var running = false

    /** Разрешает сервер, открывает локальный сокет и запускает io-поток. Возвращает локальный порт. */
    fun start(): Int {
        try {
            servers = resolveServer(target.host, target.port)
            serverFamilies = servers.mapTo(HashSet()) { it.family }
            scratchPin = scratch.pin()
            fromAddr = nativeHeap.alloc()
            fromLen = nativeHeap.alloc()
            callerAddr = nativeHeap.alloc()
            callerLen = nativeHeap.alloc()
            wake = WakePipe.open()
            val socket = UdpSocket.open(IpFamily.V4)
            local = socket
            val port = socket.bindLoopback()

            running = true
            val io = newSingleThreadContext(THREAD_NAME)
            dispatcher = io
            job = CoroutineScope(io).launch { runLoop() }
            return port
        } catch (t: Throwable) {
            running = false
            closeQuietly()
            wake?.close()
            wake = null
            throw t
        }
    }

    /**
     * Останавливает цикл и ждёт завершения io-потока (сокеты закрывает он сам) — иначе при stop→start
     * старый локальный сокет кратко жил бы рядом с новым. Ожидание ограничено [JOIN_TIMEOUT_MS].
     */
    suspend fun stop() {
        running = false
        wake?.wake()
        val current = job ?: return
        val finished = withTimeoutOrNull(JOIN_TIMEOUT_MS) { current.join() } != null
        if (finished) {
            // поток свободен: закрыть диспетчер (ждёт свой воркер) и пайп безопасно
            dispatcher?.close()
            dispatcher = null
            wake?.close()
            wake = null
        } else {
            Log.w(TAG, "io-поток не завершился за $JOIN_TIMEOUT_MS мс — сокеты он закроет сам, когда выйдет")
        }
        job = null
    }

    private fun runLoop() {
        try {
            loop()
        } catch (t: Throwable) {
            // необработанное исключение в корутине на Kotlin/Native роняет процесс — глушим и логируем
            Log.e(TAG, "io-цикл упал", t)
        } finally {
            running = false
            closeQuietly()
        }
    }

    private fun loop() {
        var lastTickNanos = clock()
        while (running) {
            val beforePoll = clock()
            if (rescanRequested || beforePoll - lastScanNanos >= RESCAN_NANOS) rescan(beforePoll)
            if (pollDirty) rebuildPollSet()
            val fds = pollFds ?: return
            val count = POLL_FIXED + pollLinks.size
            val ready = poll(fds, count.convert(), TICK_MS)
            if (!running) break
            val now = clock()
            if (ready < 0) {
                val code = errno
                if (code != EINTR && now - lastLoopErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                    lastLoopErrorNanos = now
                    Log.w(TAG, "poll failed: ${PosixException("poll", code).message}")
                }
            } else if (ready > 0) {
                if (fds[0].revents.toInt() != 0) wake?.drain()
                if (fds[1].revents.toInt() and READ_EVENTS != 0) readLocal(now)
                for (i in pollLinks.indices) {
                    if (fds[POLL_FIXED + i].revents.toInt() and READ_EVENTS != 0) readLink(pollLinks[i], now)
                }
            }
            if (now - lastTickNanos >= TICK_NANOS) {
                scheduler.onEvent(SchedulerEvent.Tick(now), now, this)
                lastTickNanos = now
                // на каждом тике: по очереди и зависанию линков автобитрейт снижает поток
                publishSnapshot(now)
                if (now - lastSummaryNanos >= SUMMARY_NANOS) {
                    logSummary()
                    lastSummaryNanos = now
                }
            }
        }
    }

    /** Сверяет линки с интерфейсами: пропавшие (или сменившие адрес) — вниз, новые — вверх. */
    private fun rescan(now: Long) {
        lastScanNanos = now
        rescanRequested = false
        val candidates = try {
            selectLinkCandidates(scan(), serverFamilies)
        } catch (t: Throwable) {
            if (now - lastLoopErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                lastLoopErrorNanos = now
                Log.w(TAG, "опрос интерфейсов не удался: $t")
            }
            return
        }
        val wanted = candidates.mapTo(HashSet()) { it.key }
        val gone = links.values.filter { it.candidate.key !in wanted }
        for (link in gone) removeLink(link, now)
        for (candidate in candidates) {
            if (keyToId.containsKey(candidate.key)) continue
            val failed = failedAt[candidate.key]
            if (failed != null && now - failed < RETRY_NANOS) continue
            addLink(candidate, now)
        }
        failedAt.keys.retainAll(wanted)
    }

    private fun addLink(candidate: LinkCandidate, now: Long) {
        val server = servers.firstOrNull { it.family == candidate.family } ?: return
        val socket = try {
            openSocket(candidate, server)
        } catch (t: Throwable) {
            onAddLinkFailed(candidate, now, t)
            return
        }
        failedAt.remove(candidate.key)
        val id = nextLinkId++
        val link = UdpLink(id, candidate, socket)
        links[id] = link
        keyToId[candidate.key] = id
        pollDirty = true
        Log.i(TAG, "link #$id up: ${candidate.transport} ${candidate.name} (${candidate.address}) → $server:${target.port}")
        scheduler.onEvent(SchedulerEvent.LinkUp(id, candidate.transport), now, this)
        publishSnapshot(now)
    }

    private fun openSocket(candidate: LinkCandidate, server: ResolvedAddress): UdpSocket {
        val ifIndex = if_nametoindex(candidate.name).toInt()
        if (ifIndex == 0) throw PosixException("if_nametoindex(${candidate.name})", errno)
        val socket = UdpSocket.open(candidate.family)
        try {
            socket.bindToInterface(candidate.family, ifIndex)
            socket.connect(server)
            return socket
        } catch (t: Throwable) {
            socket.close()
            throw t
        }
    }

    override fun reopenLink(linkId: Int): Boolean {
        val link = links[linkId] ?: return false
        val server = servers.firstOrNull { it.family == link.candidate.family } ?: return false
        return try {
            val socket = openSocket(link.candidate, server)
            link.socket.close()
            link.socket = socket
            pollDirty = true
            Log.i(TAG, "link #$linkId ${link.transport}: новый сокет — прежний адрес сервер числит за другой группой")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "reopenLink failed on #$linkId ${link.transport}: ${t.message}")
            false
        }
    }

    private fun onAddLinkFailed(candidate: LinkCandidate, now: Long, error: Throwable) {
        failedAt[candidate.key] = now
        Log.w(TAG, "addLink failed for ${candidate.transport} ${candidate.name}: ${error.message}")
    }

    private fun removeLink(link: UdpLink, now: Long) {
        links.remove(link.id)
        keyToId.remove(link.candidate.key)
        pollDirty = true
        Log.i(TAG, "link #${link.id} down: ${link.transport} ${link.candidate.name}")
        scheduler.onEvent(SchedulerEvent.LinkDown(link.id), now, this)
        link.socket.close()
        publishSnapshot(now)
    }

    private fun rebuildPollSet() {
        val needed = POLL_FIXED + links.size
        if (needed > pollCapacity) {
            pollFds?.let { nativeHeap.free(it) }
            pollCapacity = needed + POLL_SPARE
            pollFds = nativeHeap.allocArray(pollCapacity)
        }
        val fds = pollFds ?: return
        fds[0].watch(wake?.readFd ?: -1)
        fds[1].watch(local?.fd ?: -1)
        pollLinks.clear()
        for (link in links.values) {
            fds[POLL_FIXED + pollLinks.size].watch(link.socket.fd)
            pollLinks.add(link)
        }
        pollDirty = false
    }

    private fun pollfd.watch(descriptor: Int) {
        fd = descriptor // отрицательный дескриптор poll пропускает
        events = POLLIN.toShort()
        revents = 0
    }

    private fun readLocal(now: Long) {
        val socket = local ?: return
        val buf = scratchPin?.addressOf(0) ?: return
        val from = fromAddr ?: return
        val fromLength = fromLen ?: return
        val caller = callerAddr ?: return
        val callerLength = callerLen ?: return
        // вычитываем пачку датаграмм за одно пробуждение poll — на высоком битрейте их сотни в секунду
        repeat(MAX_READS_PER_WAKE) {
            val n = try {
                socket.recvFrom(buf, BUF_SIZE, from.ptr.reinterpret(), fromLength, sizeOf<sockaddr_storage>().toInt())
            } catch (t: Throwable) {
                if (now - lastLocalErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                    lastLocalErrorNanos = now
                    Log.w(TAG, "readLocal failed: ${t.message}")
                }
                return
            }
            if (n < 0) return
            memcpy(caller.ptr, from.ptr, fromLength.value.convert())
            callerLength.value = fromLength.value
            if (!hasCaller) {
                hasCaller = true
                Log.i(TAG, "локальный SRT-кейлер подключился: ${describeCaller()}")
            }
            scheduler.onEvent(SchedulerEvent.LocalSrtPacket(scratch, n), now, this)
        }
    }

    private fun readLink(link: UdpLink, now: Long) {
        val buf = scratchPin?.addressOf(0) ?: return
        repeat(MAX_READS_PER_WAKE) {
            val n = try {
                link.socket.recv(buf, BUF_SIZE)
            } catch (t: Throwable) {
                if (now - link.lastReadErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                    link.lastReadErrorNanos = now
                    Log.w(TAG, "readLink failed on #${link.id} ${link.transport}: ${t.message}")
                }
                return
            }
            if (n <= 0) return
            logRegPacket("←", link, scratch, n)
            scheduler.onEvent(SchedulerEvent.LinkPacket(link.id, scratch, n), now, this)
        }
    }

    override fun sendOnLink(linkId: Int, data: ByteArray, length: Int): Boolean {
        val link = links[linkId] ?: return false
        return try {
            logRegPacket("→", link, data, length)
            val sent = link.socket.send(data, length)
            if (sent > 0) {
                link.bytesSent += sent
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            val now = clock()
            if (now - link.lastSendErrorNanos >= ERROR_LOG_THROTTLE_NANOS) {
                link.lastSendErrorNanos = now
                Log.w(TAG, "sendOnLink failed on #${link.id} ${link.transport}: ${t.message}")
            }
            // интерфейс, похоже, ушёл или сменил адрес — не ждём секундного опроса
            if (t is PosixException && t.code in NETWORK_GONE_ERRNO) rescanRequested = true
            false
        }
    }

    override fun sendToLocal(data: ByteArray, length: Int) {
        if (!hasCaller) return
        val socket = local ?: return
        val caller = callerAddr ?: return
        val callerLength = callerLen ?: return
        try {
            socket.sendTo(data, length, caller.ptr.reinterpret(), callerLength.value.toInt())
        } catch (t: Throwable) {
            Log.w(TAG, "sendToLocal failed", t)
        }
    }

    private fun describeCaller(): String {
        val caller = callerAddr ?: return "?"
        val length = callerLen?.value?.toInt() ?: return "?"
        val host = numericHost(caller.ptr.reinterpret(), length) ?: "?"
        val port = swapShort(caller.ptr.reinterpret<sockaddr_in>().pointed.sin_port.toInt())
        return "$host:$port"
    }

    /** Раз в секунду пересчитывает скорость каждого линка и публикует снимок. Только io-поток. */
    private fun publishSnapshot(now: Long) {
        val infos = links.values.map { link ->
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
            LinkInfo(
                id = link.id,
                transport = link.transport,
                reg = reg,
                alive = scheduler.isAlive(link.id, now),
                sendRateKbps = link.sendRateKbps,
                queueMs = scheduler.queueMsOf(link.id, now),
                inFlight = scheduler.inFlightOf(link.id),
                window = scheduler.windowOf(link.id),
                spare = spare,
                held = scheduler.heldOf(link.id),
            )
        }
        onLinksSnapshot(infos)
    }

    /** Однострочная сводка для диагностики по логам. */
    private fun logSummary() {
        val linksSummary = links.values.joinToString(" | ") { link ->
            "#${link.id} ${link.transport} ${link.candidate.name} ${scheduler.regOf(link.id)} ${link.sendRateKbps}kbps${if (scheduler.isSpare(link.id)) " запас" else ""}"
        }.ifEmpty { "нет линков" }
        Log.i(
            TAG,
            "сводка: target=${servers.joinToString(",")}:${target.port} " +
                "group=${if (scheduler.isEstablished) "est" else "PENDING"} " +
                "caller=${if (hasCaller) "да" else "НЕТ"} :: $linksSummary",
        )
    }

    /** Логирует только регистрационные srtla-пакеты (REG1..REG_NAK), не данные и не keepalive. */
    private fun logRegPacket(direction: String, link: UdpLink, data: ByteArray, len: Int) {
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

    /** Закрывает сокеты и освобождает нативную память. io-поток в конце цикла или start при ошибке. */
    private fun closeQuietly() {
        if (closed) return
        closed = true
        for (link in links.values) runCatching { link.socket.close() }
        links.clear()
        keyToId.clear()
        pollLinks.clear()
        runCatching { local?.close() }
        local = null
        pollFds?.let { nativeHeap.free(it) }
        pollFds = null
        fromAddr?.let { nativeHeap.free(it) }
        fromAddr = null
        fromLen?.let { nativeHeap.free(it) }
        fromLen = null
        callerAddr?.let { nativeHeap.free(it) }
        callerAddr = null
        callerLen?.let { nativeHeap.free(it) }
        callerLen = null
        hasCaller = false
        scratchPin?.unpin()
        scratchPin = null
        onLinksSnapshot(emptyList())
    }

    private companion object {
        const val TAG = "SrtlaIo"
        const val THREAD_NAME = "srtla-io"
        const val BUF_SIZE = PacketType.MTU + 512
        const val TICK_MS = 200
        const val JOIN_TIMEOUT_MS = 500L
        const val TICK_NANOS = 200_000_000L
        const val RATE_NANOS = 1_000_000_000L
        const val SUMMARY_NANOS = 5_000_000_000L
        const val RESCAN_NANOS = 1_000_000_000L
        const val RETRY_NANOS = 5_000_000_000L
        const val ERROR_LOG_THROTTLE_NANOS = 2_000_000_000L
        const val MAX_READS_PER_WAKE = 64
        const val POLL_FIXED = 2
        const val POLL_SPARE = 4
        val READ_EVENTS = POLLIN or POLLERR or POLLHUP
        val NETWORK_GONE_ERRNO = setOf(ENETDOWN, ENETUNREACH, EHOSTUNREACH, EADDRNOTAVAIL)
    }
}
