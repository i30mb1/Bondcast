package n7.srtla.scheduler

import n7.srtla.protocol.PacketType
import n7.srtla.protocol.SrtInspector

/**
 * Рукопожатие и закрытие SRT. Это пара пакетов, от которых зависит весь эфир, а какой линк сейчас быстрый, до
 * первых данных не известно, — поэтому они уходят по всем живым линкам сразу. Лишнюю копию сервер отбрасывает.
 */
internal class SessionSetup {
    private val held = ByteArray(PacketType.MTU)
    private var heldLength = 0
    private var heldAtNanos = 0L

    /** Сервер подтверждал данные этого соединения. Пока нет, закрытие с его стороны значит отказ. */
    private var carried = false

    fun isSetup(type: Int): Boolean = type == PacketType.SRT_HANDSHAKE || type == PacketType.SRT_SHUTDOWN

    fun onLocal(type: Int, data: ByteArray, length: Int, links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        if (type == PacketType.SRT_HANDSHAKE && length <= held.size) {
            carried = false
            data.copyInto(held, endIndex = length)
            heldLength = length
            heldAtNanos = nowNanos
        }
        for (link in links) if (link.enabled && !link.timedOut(nowNanos)) send(link, data, length, nowNanos, sink)
    }

    /** Линк только что заработал: libsrt повторит рукопожатие через четверть секунды, а мы отдадим его сейчас. */
    fun onLinkReady(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        // старше — значит, libsrt эту попытку уже бросил
        if (heldLength == 0 || !link.enabled || nowNanos - heldAtNanos > HOLD_NANOS) return
        send(link, held, heldLength, nowNanos, sink)
    }

    /** @return true — сервер отказал в соединении. */
    fun onServer(type: Int, data: ByteArray, length: Int): Boolean = when (type) {
        PacketType.SRT_ACK -> {
            carried = true
            false
        }
        PacketType.SRT_HANDSHAKE -> {
            heldLength = 0
            SrtInspector.isHandshakeReject(data, length)
        }
        PacketType.SRT_SHUTDOWN -> !carried
        else -> false
    }

    private fun send(link: LinkState, data: ByteArray, length: Int, nowNanos: Long, sink: SchedulerActionSink) {
        if (sink.sendOnLink(link.id, data, length)) link.lastSentNanos = nowNanos
    }

    private companion object {
        const val HOLD_NANOS = 300_000_000L
    }
}
