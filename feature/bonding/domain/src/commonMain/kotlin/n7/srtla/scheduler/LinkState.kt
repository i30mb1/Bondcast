package n7.srtla.scheduler

import kotlin.math.max
import kotlin.math.min

public enum class RegState { NONE, WAIT_REG2, WAIT_REG3, ACTIVE }

internal class LinkState(
    val id: Int,
    val transport: Transport,
    var priority: Int,
    private val params: WindowParams,
) {
    var window: Int = params.windowDef * params.windowMult
    var inFlight: Int = 0
    val pktLog: IntArray = IntArray(params.pktLogSize) { -1 }
    var pktIdx: Int = 0
    var lastRcvdNanos: Long = 0L
    var lastSentNanos: Long = 0L
    var lastReg2Nanos: Long = 0L
    var reg: RegState = RegState.NONE
    var enabled: Boolean = true

    /** Сокет линка не принял текущий пакет; живёт до следующего пакета. */
    var refused: Boolean = false

    // отдельно от pktLog: там запись стирает общий SRT ACK, а он приходит раньше подтверждения линка
    private val sentSeqnums = IntArray(params.sentLogSize) { -1 }
    private val sentNanos = LongArray(params.sentLogSize)
    private var sentIdx = 0

    /** Задержка подтверждений линка и её минимум за два последних окна по [DELAY_FLOOR_NANOS]. 0 — не измерена. */
    private var ackDelayNanos: Long = 0L
    private var floorNanos: Long = Long.MAX_VALUE
    private var prevFloorNanos: Long = Long.MAX_VALUE
    private var floorSinceNanos: Long = 0L

    /** Сколько пакетов ушло после последнего подтверждения и с какого момента оно обязано было прийти. */
    private var unconfirmedPackets: Int = 0
    private var ackDueSinceNanos: Long = 0L

    fun reset() {
        unconfirmedPackets = 0
        ackDelayNanos = 0L
        floorNanos = Long.MAX_VALUE
        prevFloorNanos = Long.MAX_VALUE
        sentSeqnums.fill(-1)
        window = params.windowMin * params.windowMult
        inFlight = 0
        pktLog.fill(-1)
        pktIdx = 0
        lastRcvdNanos = 0L
        lastSentNanos = 0L
    }

    fun timedOut(nowNanos: Long): Boolean = lastRcvdNanos + params.connTimeoutNanos < nowNanos

    /**
     * Линк принимает пакеты, но они не доходят. Смотреть на любой входящий пакет мало: SRT ACK сервер
     * рассылает по всем линкам, и при обрыве в одну сторону линк выглядел бы живым.
     */
    fun stalled(nowNanos: Long): Boolean {
        val limit = if (ackDelayNanos == 0L) {
            params.stallMaxNanos
        } else {
            min(max(params.stallNanos, ackDelayNanos * 2), params.stallMaxNanos)
        }
        return silenceNanos(nowNanos) > limit
    }

    /**
     * Линк молчит давно. Ответ на keepalive вернул бы его в работу, но вдруг сервер на них не отвечает, —
     * тогда проверить можно только данными.
     */
    fun retryIfSilentFor(nanos: Long, nowNanos: Long) {
        if (silenceNanos(nowNanos) > nanos) unconfirmedPackets = 0
    }

    /** Насколько подтверждения линка опаздывают против его же нормы, мс: это очередь в его сети. */
    fun queueMs(nowNanos: Long): Int {
        val floor = min(floorNanos, prevFloorNanos)
        if (ackDelayNanos == 0L || floor == Long.MAX_VALUE) return 0
        return ((max(ackDelayNanos, silenceNanos(nowNanos)) - floor) / 1_000_000L).coerceAtLeast(0L).toInt()
    }

    private fun silenceNanos(nowNanos: Long): Long =
        if (unconfirmedPackets >= params.stallMinPackets) nowNanos - ackDueSinceNanos else 0L

    /** Линк подтвердил пакет [seqnum]. */
    fun onAck(seqnum: Int, nowNanos: Long) {
        unconfirmedPackets = 0
        val logIdx = if (seqnum < 0) -1 else sentSeqnums.indexOf(seqnum)
        if (logIdx >= 0) onDelay(nowNanos - sentNanos[logIdx], nowNanos)
    }

    /** Сервер вернул keepalive, отправленный в [sentAtNanos]. */
    fun onKeepaliveEcho(sentAtNanos: Long, nowNanos: Long) {
        unconfirmedPackets = 0
        onDelay(nowNanos - sentAtNanos, nowNanos)
    }

    private fun onDelay(delay: Long, nowNanos: Long) {
        ackDelayNanos = if (ackDelayNanos == 0L) delay else ackDelayNanos + (delay - ackDelayNanos) / ACK_DELAY_SMOOTHING
        if (nowNanos - floorSinceNanos > DELAY_FLOOR_NANOS) {
            prevFloorNanos = floorNanos
            floorNanos = Long.MAX_VALUE
            floorSinceNanos = nowNanos
        }
        floorNanos = min(floorNanos, delay)
    }

    fun logPacket(seqnum: Int, nowNanos: Long) {
        if (++unconfirmedPackets == params.stallMinPackets) ackDueSinceNanos = nowNanos
        pktLog[pktIdx] = seqnum
        // номер ушёл по линку второй раз: чьё придёт подтверждение, не понять, такую задержку не меряем
        val earlier = sentSeqnums.indexOf(seqnum)
        if (earlier >= 0) {
            sentSeqnums[earlier] = -1
        } else {
            sentSeqnums[sentIdx] = seqnum
            sentNanos[sentIdx] = nowNanos
            sentIdx = (sentIdx + 1) % sentSeqnums.size
        }
        pktIdx++
        if (pktIdx >= pktLog.size) pktIdx = 0
        inFlight++
    }

    private companion object {
        const val ACK_DELAY_SMOOTHING = 4
        const val DELAY_FLOOR_NANOS = 10_000_000_000L
    }
}
