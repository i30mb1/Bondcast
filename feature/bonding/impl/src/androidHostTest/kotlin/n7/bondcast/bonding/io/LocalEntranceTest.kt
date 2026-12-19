package n7.bondcast.bonding.io

import android.net.Network
import n7.bondcast.bonding.SrtlaTarget
import n7.bondcast.bonding.net.NetworkProvider
import n7.srtla.protocol.GroupId
import n7.srtla.scheduler.SrtlaScheduler
import n7.srtla.scheduler.Transport
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalEntranceTest {

    @Test
    fun `адреса локальные и не повторяются дольше чем их помнит libsrt`() {
        val addresses = List(5_000) { nextLoopback() }
        assertTrue(addresses.all(InetAddress::isLoopbackAddress))
        assertEquals(addresses.size, addresses.distinct().size)
        // 0 и 255 в конце — не адреса машин
        assertTrue(addresses.all { it.address.last().toUByte().toInt() in 1..250 })
    }

    @Test
    fun `релей переезжает на новый вход и закрывает прежний`() {
        val loop = LinkIoLoop(
            target = SrtlaTarget("127.0.0.1", 9),
            scheduler = SrtlaScheduler(GroupId.random()),
            provider = object : NetworkProvider {
                override fun start(onAvailable: (Network, Transport) -> Unit, onLost: (Network) -> Unit) = Unit
                override fun stop() = Unit
            },
        )
        val first = InetSocketAddress("127.0.0.1", loop.start())
        try {
            assertTrue(isTaken(first))
            // два раза подряд: второй вход открыт раньше, чем io-поток подхватил первый
            val unused = loop.newEntrance()
            val last = loop.newEntrance()
            assertTrue(setOf(first.hostString, unused.host, last.host).size == 3)
            assertTrue(freed(first), "прежний вход не закрыт")
            assertTrue(freed(InetSocketAddress(unused.host, unused.port)), "лишний вход не закрыт")
            assertTrue(isTaken(InetSocketAddress(last.host, last.port)), "новый вход не слушает")
        } finally {
            loop.stop()
        }
    }

    private fun freed(address: InetSocketAddress): Boolean {
        repeat(50) { if (isTaken(address)) Thread.sleep(50) else return true }
        return false
    }

    private fun isTaken(address: InetSocketAddress): Boolean =
        runCatching { DatagramSocket(address).close() }.isFailure
}
