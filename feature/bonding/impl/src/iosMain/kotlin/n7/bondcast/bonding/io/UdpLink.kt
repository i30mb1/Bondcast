package n7.bondcast.bonding.io

import n7.bondcast.bonding.SessionTraffic
import n7.bondcast.bonding.net.LinkCandidate
import n7.bondcast.bonding.net.ResolvedAddress
import n7.srtla.scheduler.RegState

/** Линк бондинга на iOS: сокет, привязанный к одному интерфейсу (аналог BondingLink на Android). */
internal class UdpLink(
    val id: Int,
    val candidate: LinkCandidate,
    /** Куда ходит: внешний адрес сервера или домашний. */
    val server: ResolvedAddress,
    var socket: UdpSocket,
    private val traffic: SessionTraffic.Counter,
) {
    val transport get() = candidate.transport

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

    // для логов: последнее залогированное состояние и троттлинг ошибок чтения/отправки
    var lastLoggedReg: RegState = RegState.NONE
    var lastLoggedSpare: Boolean = false
    var lastReadErrorNanos: Long = 0
    var lastSendErrorNanos: Long = 0
}
