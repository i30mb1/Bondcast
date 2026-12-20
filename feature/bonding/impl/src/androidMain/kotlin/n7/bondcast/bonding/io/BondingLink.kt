package n7.bondcast.bonding.io

import android.net.Network
import n7.bondcast.bonding.SessionTraffic
import n7.srtla.scheduler.RegState
import n7.srtla.scheduler.Transport
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey

internal class BondingLink(
    val id: Int,
    val network: Network,
    val transport: Transport,
    channel: DatagramChannel,
    key: SelectionKey,
    private val traffic: SessionTraffic.Counter,
) {
    var channel: DatagramChannel = channel
        private set
    var key: SelectionKey = key
        private set

    /** Другой сокет той же сети; прежний закрывается вместе с ответами, которые ещё в пути. */
    fun replaceSocket(newChannel: DatagramChannel, newKey: SelectionKey) {
        runCatching { key.cancel() }
        runCatching { channel.close() }
        channel = newChannel
        key = newKey
        newKey.attach(this)
    }

    // учёт трафика для UI; пишется только из io-потока
    var bytesSent: Long = 0
        private set
    var lastRateBytes: Long = 0
    var lastRateNanos: Long = 0
    var sendRateKbps: Int = 0

    fun onSent(bytes: Int) {
        bytesSent += bytes
        traffic.add(bytes)
    }

    // для логов: последнее залогированное состояние и троттлинг ошибок сокета
    var lastLoggedReg: RegState = RegState.NONE
    var lastLoggedSpare: Boolean = false
    var lastReadErrorNanos: Long = 0
    var lastSendErrorNanos: Long = 0
}
