package n7.srtla.scheduler

import n7.srtla.protocol.SrtInspector
import kotlin.math.min

/**
 * Не даёт линку набрать очередь, которую сеть не увезёт вовремя.
 *
 * У сотовой очередь без дна: на прогулке 19.12.2026 в ней скопился 41 с видео. Оно доезжало, когда показывать
 * было уже поздно, и занимало место свежего, поэтому сеть не оправлялась минутами. Пакет, который опоздает,
 * лучше не отправлять: сервер попросит повтор, и если сеть к тому времени разгрузилась, он успеет.
 */
internal class LateGate(private val params: LateParams) {
    private var socketId = 0
    private var lastStamp = 0
    private var streamMicros = 0L
    private var bestOffsetMicros = Long.MAX_VALUE

    /** Сколько пакет уже прождал в буфере отправки. Звать один раз на пакет. */
    fun ageNanos(data: ByteArray, length: Int, nowNanos: Long): Long {
        val stamp = SrtInspector.stampMicros(data, length)
        if (stamp == 0) return 0L
        val id = SrtInspector.socketId(data, length)
        if (bestOffsetMicros == Long.MAX_VALUE || id != socketId) {
            // новое соединение — новые часы
            socketId = id
            streamMicros = 0L
            bestOffsetMicros = Long.MAX_VALUE
        } else {
            // метка — 32 бита микросекунд, раз в 71 минуту начинается сначала
            streamMicros += stamp - lastStamp
        }
        lastStamp = stamp
        val offset = nowNanos / 1_000L - streamMicros
        bestOffsetMicros = min(bestOffsetMicros, offset)
        return (offset - bestOffsetMicros) * 1_000L
    }

    /** Успеет ли пакет, если отдать его [link]. */
    fun admits(link: LinkState, ageNanos: Long, length: Int, repeat: Boolean, nowNanos: Long): Boolean {
        // свободный линк вдруг замолчал — это замирание, а не очередь: отпустит и увезёт всё разом, и отказ только
        // прибавил бы повторов. Но ждём недолго: отпустит медленным — всё отданное станет очередью
        val frozen = link.measured && link.lastQueueNanos < params.openNanos && link.queueNanos(nowNanos) < params.freezeNanos
        val expected = if (frozen) link.normNanos() else link.expectedNanos(nowNanos)
        val queue = if (link.measured) expected - link.normNanos() else 0L
        link.full = queue > if (link.full) params.openNanos else params.closeNanos
        val inTime = ageNanos + expected <= params.deadlineNanos
        val admitted = inTime && (!link.full || repeat || length < params.shortBytes)
        link.late = !admitted
        if (!admitted) link.latePackets++
        return admitted
    }
}
