package n7.bondcast.bonding.io

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.channels.DatagramChannel
import java.util.concurrent.atomic.AtomicInteger

/** Вход в бондинг для SRT на этом же телефоне. */
internal fun openLocalEntrance(address: InetAddress): DatagramChannel {
    val channel = DatagramChannel.open()
    try {
        channel.configureBlocking(false)
        channel.setOption(StandardSocketOptions.SO_RCVBUF, LOCAL_BUFFER_BYTES)
        channel.bind(InetSocketAddress(address, 0))
    } catch (t: Throwable) {
        runCatching { channel.close() }
        throw t
    }
    return channel
}

/**
 * Каждый раз новый адрес из 127.0.0.0/8 — все они локальные.
 *
 * libsrt помнит RTT по IP собеседника, порт в счёт не идёт. На одном 127.0.0.1 соединение, открытое после обрыва с
 * RTT 20 с, начинало с тех же 20 с, хотя сеть уже другая, и обрыв замечало через четверть часа вместо 5 с.
 */
internal fun nextLoopback(): InetAddress {
    val n = given.getAndIncrement().mod(OCTET * OCTET)
    return InetAddress.getByAddress(byteArrayOf(127, 10, (n / OCTET + 1).toByte(), (n % OCTET + 1).toByte()))
}

// один на процесс, как и память libsrt; помнит она 1024 адреса, повтор через 62 500 попыток ей уже не знаком
private val given = AtomicInteger()

private const val OCTET = 250
private const val LOCAL_BUFFER_BYTES = 1024 * 1024
