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

    /** Очередь у линка полная: новое видео ждёт, см. [LateGate]. */
    var full: Boolean = false

    /** Последний пакет линку не отдали: опоздал бы. Пока так, шлём keepalive — узнать, что очередь ушла. */
    var late: Boolean = false

    /** Сколько пакетов не ушло никуда, а последним отказал этот линк. */
    var heldPackets: Int = 0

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

    /** Место в [sentSeqnums], до которого линк всё подтвердил. */
    private var confirmedIdx = 0
    private var lastDelayNanos: Long = 0L
    private var lastDelayAtNanos: Long = 0L

    /** Сколько пакетов линк на самом деле доставляет. */
    val flow = FlowMeter()
    val spare = SpareState()
    val join = JoinState()
    private val backlog = LinkBacklog(params.sentLogSize)
    private val spread = DelaySpread()

    fun reset() {
        confirmedIdx = sentIdx
        lastDelayNanos = 0L
        flow.reset()
        backlog.reset()
        spare.reset()
        join.replyNanos = 0L
        full = false
        late = false
        spread.reset()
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

    fun timedOut(nowNanos: Long): Boolean = lastRcvdNanos == 0L || lastRcvdNanos + params.connTimeoutNanos < nowNanos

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

    /**
     * Насколько подтверждения линка опаздывают против его же нормы, мс: это очередь в его сети. Норма — самая
     * спокойная секунда, а не самый быстрый пакет: иначе дрожание сотовой автобитрейт принимал бы за перегрузку.
     */
    fun queueMs(nowNanos: Long): Int {
        val floor = min(floorNanos, prevFloorNanos)
        if (ackDelayNanos == 0L || floor == Long.MAX_VALUE) return 0
        return ((max(ackDelayNanos, silenceNanos(nowNanos)) - floor - calmNanos(floor)) / 1_000_000L).coerceAtLeast(0L).toInt()
    }

    private fun calmNanos(floor: Long): Long = min(spread.calmNanos(floor), params.reserve?.spreadMaxNanos ?: 0L)

    val measured: Boolean get() = ackDelayNanos != 0L

    /**
     * За сколько линк доставил бы пакет сейчас. Отставание видно раньше, чем [stalled] и [queueMs]: сервер
     * подтверждает каждый десятый пакет, и если после подтверждённого ушло больше, ответ уже обязан быть.
     */
    fun steadyDelayNanos(nowNanos: Long): Long = max(ackDelayNanos, max(silenceNanos(nowNanos), overdueNanos(nowNanos)))

    /**
     * То же, но падению задержки верим сразу: порядок внутри линка сохраняется, и раз пакет прошёл быстро, очереди
     * перед ним уже нет. Сглаженная помнила бы её ещё десяток ответов, и поток шёл бы в соседнюю, уже забитую сеть.
     */
    fun delayNanos(nowNanos: Long): Long =
        max(min(ackDelayNanos, lastDelayNanos), max(silenceNanos(nowNanos), overdueNanos(nowNanos)))

    /**
     * За сколько дойдёт пакет, отданный сейчас. [delayNanos] — про тот, что ушёл раньше, а за ним очередь могла
     * вырасти: пока она стоит, линк отдаёт всё, что может, и впереди нового — всё неподтверждённое.
     */
    fun expectedNanos(nowNanos: Long): Long {
        val delay = delayNanos(nowNanos)
        if (!measured || delay - normNanos() < QUEUE_SEEN_NANOS) return delay
        val queued = normNanos() + backlog.drainNanos(nowNanos)
        // последний подтверждённый мог простоять всю заминку, а перед новым пакетом её уже нет
        return if (backlog.flowing(nowNanos)) queued else max(delay, queued)
    }

    fun queueNanos(nowNanos: Long): Long =
        if (measured) (delayNanos(nowNanos) - normNanos()).coerceAtLeast(0L) else 0L

    /** Последний подтверждённый пакет очереди не застал: линк работал свободно. Обычный разброс — не очередь. */
    fun wasFree(calmNanos: Long): Boolean =
        measured && lastDelayNanos - normNanos() < min(spreadNanos(), params.reserve?.spreadMaxNanos ?: 0L) + calmNanos

    /** Самый свежий замер, без сглаживания, показал, что очередь рассосалась. */
    fun drained(limitNanos: Long, nowNanos: Long): Boolean =
        lastDelayNanos != 0L && nowNanos - lastDelayAtNanos < FRESH_DELAY_NANOS && lastDelayNanos - normNanos() < limitNanos

    fun normNanos(): Long = min(floorNanos, prevFloorNanos)

    /** Обычный разброс задержки этой сети, см. [DelaySpread]. */
    fun spreadNanos(): Long = spread.nanos(normNanos())

    /** Сколько пакетов ушло после последнего подтверждённого. */
    val unanswered: Int get() = (sentIdx - confirmedIdx + sentSeqnums.size) % sentSeqnums.size

    private fun overdueNanos(nowNanos: Long): Long {
        if (unanswered < params.overduePackets) return 0L
        return nowNanos - sentNanos[(confirmedIdx + params.overduePackets - 1) % sentSeqnums.size]
    }

    private fun silenceNanos(nowNanos: Long): Long =
        if (unconfirmedPackets >= params.stallMinPackets) nowNanos - ackDueSinceNanos else 0L

    /** Линк подтвердил пакет [seqnum]. */
    fun onAck(seqnum: Int, nowNanos: Long) {
        unconfirmedPackets = 0
        val logIdx = if (seqnum < 0) -1 else sentSeqnums.indexOf(seqnum)
        if (logIdx >= 0) {
            confirmedIdx = (logIdx + 1) % sentSeqnums.size
            backlog.onConfirmed(logIdx, nowNanos)
            onDelay(nowNanos - sentNanos[logIdx], nowNanos)
        }
    }

    /** Сервер вернул keepalive, отправленный в [sentAtNanos]. */
    fun onKeepaliveEcho(sentAtNanos: Long, nowNanos: Long) {
        unconfirmedPackets = 0
        // порядок внутри линка сохраняется: всё, что ушло раньше, либо дошло, либо потеряно
        while (confirmedIdx != sentIdx && sentNanos[confirmedIdx] <= sentAtNanos) {
            backlog.onConfirmed(confirmedIdx, nowNanos)
            confirmedIdx = (confirmedIdx + 1) % sentSeqnums.size
        }
        onDelay(nowNanos - sentAtNanos, nowNanos)
    }

    private fun onDelay(delay: Long, nowNanos: Long) {
        spread.add(delay, nowNanos)
        lastDelayNanos = delay
        lastDelayAtNanos = nowNanos
        ackDelayNanos = if (ackDelayNanos == 0L) delay else ackDelayNanos + (delay - ackDelayNanos) / ACK_DELAY_SMOOTHING
        if (nowNanos - floorSinceNanos > DELAY_FLOOR_NANOS) {
            prevFloorNanos = floorNanos
            floorNanos = Long.MAX_VALUE
            floorSinceNanos = nowNanos
        }
        floorNanos = min(floorNanos, delay)
    }

    fun logPacket(seqnum: Int, bytes: Int, nowNanos: Long) {
        if (++unconfirmedPackets == params.stallMinPackets) ackDueSinceNanos = nowNanos
        pktLog[pktIdx] = seqnum
        // номер ушёл по линку второй раз: чьё придёт подтверждение, не понять, такую задержку не меряем
        val earlier = sentSeqnums.indexOf(seqnum)
        if (earlier >= 0) {
            sentSeqnums[earlier] = -1
            backlog.onRepeat(bytes)
        } else {
            sentSeqnums[sentIdx] = seqnum
            sentNanos[sentIdx] = nowNanos
            backlog.onSent(sentIdx, bytes)
            sentIdx = (sentIdx + 1) % sentSeqnums.size
        }
        pktIdx++
        if (pktIdx >= pktLog.size) pktIdx = 0
        inFlight++
    }

    private companion object {
        const val ACK_DELAY_SMOOTHING = 4
        const val QUEUE_SEEN_NANOS = 60_000_000L
        const val DELAY_FLOOR_NANOS = 10_000_000_000L

        /** Свободному линку keepalive уходит раз в секунду, ответ старше — уже не про сейчас. */
        const val FRESH_DELAY_NANOS = 2_500_000_000L
    }
}
