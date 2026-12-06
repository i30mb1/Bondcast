@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.bonding.io

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import n7.bondcast.bonding.net.IpFamily
import n7.bondcast.bonding.net.ResolvedAddress
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.ENOBUFS
import platform.posix.EWOULDBLOCK
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.IPPROTO_IP
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_UDP
import platform.posix.IPV6_BOUND_IF
import platform.posix.IP_BOUND_IF
import platform.posix.O_NONBLOCK
import platform.posix.SOCK_DGRAM
import platform.posix.bind
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getsockname
import platform.posix.recv
import platform.posix.recvfrom
import platform.posix.send
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.strerror

/** Ошибка системного вызова: имя вызова и errno с текстом. */
internal class PosixException(call: String, val code: Int) :
    Exception("$call: ${strerror(code)?.toKString()} (errno=$code)")

/**
 * Тонкая обёртка над неблокирующим UDP-сокетом BSD. Без аллокаций на пакет: принимает в
 * заранее закреплённый буфер, отправляет из ByteArray шедулера через usePinned.
 * Не потокобезопасна — ею пользуется только io-поток (и поток start/stop до его запуска и после).
 */
internal class UdpSocket private constructor(val fd: Int) {

    private var closed = false

    /** Сокет ходит только через этот интерфейс (IP_BOUND_IF / IPV6_BOUND_IF), как Network.bindSocket. */
    fun bindToInterface(family: IpFamily, ifIndex: Int) {
        memScoped {
            val value = alloc<IntVar>()
            value.value = ifIndex
            val (level, option) = when (family) {
                IpFamily.V4 -> IPPROTO_IP to IP_BOUND_IF
                IpFamily.V6 -> IPPROTO_IPV6 to IPV6_BOUND_IF
            }
            check(setsockopt(fd, level, option, value.ptr, sizeOf<IntVar>().convert()) == 0, "setsockopt(BOUND_IF)")
        }
    }

    fun connect(address: ResolvedAddress) {
        address.sockaddr.usePinned { pinned ->
            val sa = pinned.addressOf(0).reinterpret<sockaddr>()
            check(connect(fd, sa, address.sockaddr.size.convert()) == 0, "connect")
        }
    }

    /** Привязка к 127.0.0.1 на свободный порт; возвращает порт. */
    fun bindLoopback(): Int = memScoped {
        val addr = alloc<sockaddr_in>()
        addr.sin_len = sizeOf<sockaddr_in>().convert()
        addr.sin_family = AF_INET.convert()
        addr.sin_port = 0u
        addr.sin_addr.s_addr = LOOPBACK_NET_ORDER
        check(bind(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0, "bind(127.0.0.1)")
        val len = alloc<socklen_tVar>()
        len.value = sizeOf<sockaddr_in>().convert()
        check(getsockname(fd, addr.ptr.reinterpret(), len.ptr) == 0, "getsockname")
        swapShort(addr.sin_port.toInt())
    }

    /** Число принятых байт или -1, если читать нечего (EAGAIN). Остальные ошибки — исключение. */
    fun recv(buf: CPointer<ByteVar>, size: Int): Int {
        val n = recv(fd, buf, size.convert(), 0).toInt()
        return if (n >= 0) n else wouldBlockOrThrow("recv")
    }

    /** Как [recv], но ещё пишет адрес отправителя в [from] и его длину в [fromLen]. */
    fun recvFrom(buf: CPointer<ByteVar>, size: Int, from: CPointer<sockaddr>, fromLen: socklen_tVar, fromCapacity: Int): Int {
        fromLen.value = fromCapacity.convert()
        val n = recvfrom(fd, buf, size.convert(), 0, from, fromLen.ptr).toInt()
        return if (n >= 0) n else wouldBlockOrThrow("recvfrom")
    }

    /** Отправка в подключённый сокет. 0 — буфер ядра полон (EAGAIN/ENOBUFS), пакет отброшен. */
    fun send(data: ByteArray, length: Int): Int {
        if (length <= 0) return 0
        val n = data.usePinned { send(fd, it.addressOf(0), length.convert(), 0).toInt() }
        return if (n >= 0) n else droppedOrThrow("send")
    }

    fun sendTo(data: ByteArray, length: Int, to: CPointer<sockaddr>, toLen: Int): Int {
        if (length <= 0) return 0
        val n = data.usePinned { sendto(fd, it.addressOf(0), length.convert(), 0, to, toLen.convert()).toInt() }
        return if (n >= 0) n else droppedOrThrow("sendto")
    }

    fun close() {
        if (closed) return
        closed = true
        platform.posix.close(fd)
    }

    private fun wouldBlockOrThrow(call: String): Int {
        val code = errno
        if (code == EAGAIN || code == EWOULDBLOCK || code == EINTR) return -1
        throw PosixException(call, code)
    }

    private fun droppedOrThrow(call: String): Int {
        val code = errno
        if (code == EAGAIN || code == EWOULDBLOCK || code == ENOBUFS || code == EINTR) return 0
        throw PosixException(call, code)
    }

    private fun check(ok: Boolean, call: String) {
        if (!ok) throw PosixException(call, errno)
    }

    companion object {
        // 127.0.0.1 в сетевом порядке байт; все iOS-устройства и симуляторы arm64 — little-endian
        private val LOOPBACK_NET_ORDER: UInt = 0x0100007Fu

        fun open(family: IpFamily): UdpSocket {
            val domain = if (family == IpFamily.V4) AF_INET else AF_INET6
            val fd = socket(domain, SOCK_DGRAM, IPPROTO_UDP)
            if (fd < 0) throw PosixException("socket", errno)
            val socket = UdpSocket(fd)
            try {
                setNonBlocking(fd)
            } catch (t: Throwable) {
                socket.close()
                throw t
            }
            return socket
        }
    }
}

/** Переводит дескриптор в неблокирующий режим. */
internal fun setNonBlocking(fd: Int) {
    val flags = fcntl(fd, F_GETFL)
    if (flags < 0 || fcntl(fd, F_SETFL, flags or O_NONBLOCK) < 0) throw PosixException("fcntl(O_NONBLOCK)", errno)
}

/** htons/ntohs: порядок байт 16-битного числа (макросов из <arpa/inet.h> в cinterop нет). */
internal fun swapShort(value: Int): Int = ((value and 0xFF) shl 8) or ((value shr 8) and 0xFF)
