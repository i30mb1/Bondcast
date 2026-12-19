package n7.bondcast.stream

import kotlin.math.max

/**
 * [ConfirmedBytes] для платформы, где видно только счётчики libsrt, а не то, что ей отдали (iOS).
 *
 * «Ушло из буфера» включает и выброшенное, а среди выброшенного есть и то, что отправить не успели. Вычитать всё разом
 * нельзя: за одну забитую минуту число ушло бы в минус и дальше стояло на нуле, хотя сеть давно везёт. Поэтому считаем
 * по кускам между замерами, и ни один кусок не меньше нуля. Это оценка снизу.
 */
public class ConfirmedEstimate {
    private var lastLeft = 0L
    private var lastDropped = 0
    private var confirmed = 0L

    /** @param leftBytes отправлено без повторов минус то, что ещё в пути. */
    public fun total(leftBytes: Long, droppedPackets: Int): Long {
        // счётчики пошли сначала — это новое соединение
        if (droppedPackets < lastDropped) reset()
        confirmed += max(0L, leftBytes - lastLeft - (droppedPackets - lastDropped) * PACKET_BYTES)
        lastLeft = leftBytes
        lastDropped = droppedPackets
        return confirmed
    }

    public fun reset() {
        lastLeft = 0L
        lastDropped = 0
        confirmed = 0L
    }

    private companion object {
        /** Пакет SRT с TS: 1316 байт данных и 44 — заголовки. */
        const val PACKET_BYTES = 1_360L
    }
}
