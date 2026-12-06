@file:OptIn(ExperimentalForeignApi::class)

package n7.bondcast.bonding.net

import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import n7.bondcast.bonding.io.PosixException
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_RUNNING
import platform.posix.IFF_UP
import platform.posix.errno
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6

/**
 * Снимок сетевых интерфейсов через getifaddrs: по записи на каждый адрес интерфейса.
 * Дёшево (без сети и DNS), io-поток зовёт раз в секунду — так замечаются и новые, и пропавшие линки.
 */
internal fun scanInterfaces(): List<InterfaceEntry> = memScoped {
    val head = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(head.ptr) != 0) throw PosixException("getifaddrs", errno)
    val out = ArrayList<InterfaceEntry>()
    try {
        var cur = head.value
        while (cur != null) {
            val ifa = cur.pointed
            val name = ifa.ifa_name?.toKString()
            if (name != null) {
                val flags = ifa.ifa_flags.toInt()
                val sa = ifa.ifa_addr
                val family = when (sa?.pointed?.sa_family?.toInt()) {
                    AF_INET -> IpFamily.V4
                    AF_INET6 -> IpFamily.V6
                    else -> null
                }
                val address = when (family) {
                    IpFamily.V4 -> numericHost(sa!!, sizeOf<sockaddr_in>().toInt())
                    IpFamily.V6 -> numericHost(sa!!, sizeOf<sockaddr_in6>().toInt())
                    null -> null
                }
                out += InterfaceEntry(
                    name = name,
                    up = flags and IFF_UP != 0,
                    running = flags and IFF_RUNNING != 0,
                    loopback = flags and IFF_LOOPBACK != 0,
                    family = family,
                    address = address,
                )
            }
            cur = ifa.ifa_next
        }
    } finally {
        freeifaddrs(head.value)
    }
    out
}
