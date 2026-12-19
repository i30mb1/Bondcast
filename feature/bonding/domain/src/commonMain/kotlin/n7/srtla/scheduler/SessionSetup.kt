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

    /** libsrt уже на втором шаге: ответ на первый она получила. */
    private var secondStep = false

    fun isSetup(type: Int): Boolean = type == PacketType.SRT_HANDSHAKE || type == PacketType.SRT_SHUTDOWN

    fun onLocal(type: Int, data: ByteArray, length: Int, links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        if (type == PacketType.SRT_HANDSHAKE && length <= held.size) {
            carried = false
            secondStep = !SrtInspector.isHandshakeInduction(data, length)
            data.copyInto(held, endIndex = length)
            heldLength = length
            heldAtNanos = nowNanos
        }
        for (link in links) if (link.enabled && !link.timedOut(nowNanos)) send(link, data, length, nowNanos, sink)
    }

    /** Линк только что заработал: libsrt повторит рукопожатие через 0,25–1 с, а мы отдадим его сейчас. */
    fun onLinkReady(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        // старше — значит, libsrt эту попытку уже бросил
        val fresh = if (SrtInspector.isHandshakeInduction(held, heldLength)) HOLD_INDUCTION_NANOS else HOLD_NANOS
        if (heldLength == 0 || !link.enabled || nowNanos - heldAtNanos > fresh) return
        send(link, held, heldLength, nowNanos, sink)
    }

    /**
     * Ответ на первый шаг, дошедший по медленному линку, когда эфир уже начался по быстрому. libsrt в соединении
     * принимает его за чужого и шлёт серверу отказ, а тот рвёт эфир. Раз она уже на втором шаге, ответ не нужен.
     */
    fun isLate(type: Int, data: ByteArray, length: Int): Boolean =
        secondStep && type == PacketType.SRT_HANDSHAKE && SrtInspector.isHandshakeInduction(data, length)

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

        // С блокирующим сокетом libsrt повторяет раз в секунду. Первый шаг рукопожатия безвреден и опоздав: сервер
        // ничего не заводит. Опоздавший второй завёл бы у него эфир без хозяина, и новому он отвечал бы «занято»
        const val HOLD_INDUCTION_NANOS = 1_100_000_000L
    }
}
