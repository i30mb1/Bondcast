@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.bonding.net

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.IPPROTO_UDP
import platform.posix.NI_MAXHOST
import platform.posix.NI_NUMERICHOST
import platform.posix.SOCK_DGRAM
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.gai_strerror
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.sockaddr

/** Адрес srtla-сервера: готовая sockaddr (с портом) для connect и строка для логов. */
internal class ResolvedAddress(val family: IpFamily, val sockaddr: ByteArray, val display: String) {
    override fun toString(): String = if (family == IpFamily.V6) "[$display]" else display
}

internal class ResolveException(host: String, message: String) : Exception("не удалось разрешить $host: $message")

/**
 * Разрешает хост сервера во все его адреса (IPv4 и IPv6) через getaddrinfo — блокирующий вызов,
 * звать не с главного потока. Пустой результат — исключение, как InetAddress.getByName на Android.
 */
internal fun resolveServer(host: String, port: Int): List<ResolvedAddress> = memScoped {
    val hints = alloc<addrinfo>()
    hints.ai_family = AF_UNSPEC
    hints.ai_socktype = SOCK_DGRAM
    hints.ai_protocol = IPPROTO_UDP
    val result = alloc<CPointerVar<addrinfo>>()
    val rc = getaddrinfo(host, port.toString(), hints.ptr, result.ptr)
    if (rc != 0) throw ResolveException(host, gai_strerror(rc)?.toKString() ?: "код $rc")
    val out = ArrayList<ResolvedAddress>()
    try {
        var cur = result.value
        while (cur != null) {
            val ai = cur.pointed
            val sa = ai.ai_addr
            val family = when (ai.ai_family) {
                AF_INET -> IpFamily.V4
                AF_INET6 -> IpFamily.V6
                else -> null
            }
            if (sa != null && family != null) {
                val len = ai.ai_addrlen.toInt()
                val display = numericHost(sa, len) ?: "?"
                if (out.none { it.display == display }) {
                    out += ResolvedAddress(family, sa.reinterpret<ByteVar>().readBytes(len), display)
                }
            }
            cur = ai.ai_next
        }
    } finally {
        freeaddrinfo(result.value)
    }
    if (out.isEmpty()) throw ResolveException(host, "нет адресов IPv4/IPv6")
    out
}

/** Адрес из sockaddr в виде строки (getnameinfo с NI_NUMERICHOST, без DNS). */
internal fun numericHost(sa: CPointer<sockaddr>, len: Int): String? = memScoped {
    val buf = allocArray<ByteVar>(NI_MAXHOST)
    val rc = getnameinfo(sa, len.convert(), buf, NI_MAXHOST.convert(), null, 0u, NI_NUMERICHOST)
    if (rc == 0) buf.toKString() else null
}
