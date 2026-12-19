@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.home

import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.Buffer
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.EAGAIN
import platform.posix.EINPROGRESS
import platform.posix.EINTR
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.IPPROTO_IP
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_TCP
import platform.posix.IPV6_BOUND_IF
import platform.posix.IP_BOUND_IF
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getsockopt
import platform.posix.if_nametoindex
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.socket
import platform.posix.socklen_tVar
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Обмен по TCP через интерфейс [interfaceName]. Блокирует поток, но [isActive] проверяет каждые [SLICE_MS]. */
internal fun tcpExchange(interfaceName: String, host: String, port: Int, request: ByteArray, isActive: () -> Boolean): ByteArray? =
    memScoped {
        val hints = alloc<addrinfo>()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        hints.ai_protocol = IPPROTO_TCP
        val found = alloc<CPointerVar<addrinfo>>()
        if (getaddrinfo(host, port.toString(), hints.ptr, found.ptr) != 0) return@memScoped null
        try {
            val address = found.value?.pointed ?: return@memScoped null
            val fd = socket(address.ai_family, SOCK_STREAM, IPPROTO_TCP)
            if (fd < 0) return@memScoped null
            try {
                val until = TimeSource.Monotonic.markNow() + CONNECT_TIMEOUT_MS.milliseconds
                val ready = { events: Int -> awaitReady(fd, events) { isActive() && !until.hasPassedNow() } }
                if (!prepare(fd, address.ai_family == AF_INET6, interfaceName)) return@memScoped null
                if (connect(fd, address.ai_addr, address.ai_addrlen) != 0) {
                    if (errno != EINPROGRESS || !ready(POLLOUT) || !connected(fd)) return@memScoped null
                }
                if (sendAll(fd, request, ready)) receiveAll(fd, ready) else null
            } finally {
                close(fd)
            }
        } finally {
            freeaddrinfo(found.value)
        }
    }

private fun prepare(fd: Int, v6: Boolean, interfaceName: String): Boolean = memScoped {
    val index = if_nametoindex(interfaceName).toInt()
    if (index == 0) return@memScoped false
    val value = alloc<IntVar>()
    val size = sizeOf<IntVar>().convert<UInt>()
    value.value = 1
    // без этого запись в соединение, которое закрыл собеседник, убивает приложение сигналом
    if (setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, value.ptr, size) != 0) return@memScoped false
    value.value = index
    val bound = if (v6) {
        setsockopt(fd, IPPROTO_IPV6, IPV6_BOUND_IF, value.ptr, size)
    } else {
        setsockopt(fd, IPPROTO_IP, IP_BOUND_IF, value.ptr, size)
    }
    bound == 0 && fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) or O_NONBLOCK) == 0
}

private fun connected(fd: Int): Boolean = memScoped {
    val error = alloc<IntVar>()
    val size = alloc<socklen_tVar>()
    size.value = sizeOf<IntVar>().convert()
    getsockopt(fd, SOL_SOCKET, SO_ERROR, error.ptr, size.ptr) == 0 && error.value == 0
}

private fun sendAll(fd: Int, data: ByteArray, ready: (Int) -> Boolean): Boolean = data.usePinned { pinned ->
    var sent = 0
    while (sent < data.size) {
        val n = send(fd, pinned.addressOf(sent), (data.size - sent).convert(), 0).toInt()
        if (n > 0) sent += n else if (!mayRetry() || !ready(POLLOUT)) return@usePinned false
    }
    true
}

private fun receiveAll(fd: Int, ready: (Int) -> Boolean): ByteArray? {
    val reply = Buffer()
    val chunk = ByteArray(1024)
    while (reply.size < MAX_REPLY_BYTES) {
        val n = chunk.usePinned { recv(fd, it.addressOf(0), chunk.size.convert(), 0) }.toInt()
        when {
            n > 0 -> reply.write(chunk, 0, n)
            n == 0 -> break
            !mayRetry() || !ready(POLLIN) -> return null
        }
    }
    return reply.readByteArray()
}

private fun mayRetry() = errno == EAGAIN || errno == EINTR

/** Ждёт, пока сокет станет готов; false — время вышло или вопрос отменили. */
private fun awaitReady(fd: Int, events: Int, mayWait: () -> Boolean): Boolean = memScoped {
    val item = alloc<pollfd>()
    while (mayWait()) {
        item.fd = fd
        item.events = events.toShort()
        item.revents = 0
        val n = poll(item.ptr, 1u, SLICE_MS)
        // ошибку соединения покажет сам сокет, её poll тоже считает готовностью
        if (n > 0) return@memScoped true
        if (n < 0 && errno != EINTR) return@memScoped false
    }
    false
}

private const val SLICE_MS = 50
