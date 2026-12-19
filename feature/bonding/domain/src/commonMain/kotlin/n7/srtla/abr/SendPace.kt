package n7.srtla.abr

/**
 * Темп, который разрешаем libsrt (INPUTBW), в кбит/с потока.
 *
 * Повышаем сразу, а снижаем, только когда буфер отправки опустел. Битрейт падает как раз тогда, когда в
 * буфере лежат потерянные и неотправленные пакеты: урежь темп вместе с ним — и повторы не успеют до срока.
 */
public class SendPace {
    private var pendingKbps = 0
    private var pendingSinceNanos = 0L

    public var kbps: Int = 0
        private set

    /** Новый битрейт кодера. true — темп сменился, его надо передать сокету. */
    public fun onBitrate(bitrateKbps: Int, nowNanos: Long): Boolean {
        if (bitrateKbps >= kbps) {
            pendingKbps = 0
            return change(bitrateKbps)
        }
        if (pendingKbps == 0) pendingSinceNanos = nowNanos
        pendingKbps = bitrateKbps
        return false
    }

    /** Свежая статистика сокета. true — темп сменился, его надо передать сокету. */
    public fun onStats(sndBufferMs: Int, rttMs: Int, nowNanos: Long): Boolean {
        if (pendingKbps == 0) return false
        // неподтверждённое лежит в буфере не меньше RTT, даже когда всё хорошо
        val drained = sndBufferMs in 0..maxOf(DRAINED_MS, rttMs * 3 / 2)
        if (!drained && nowNanos - pendingSinceNanos < MAX_WAIT_NANOS) return false
        val next = pendingKbps
        pendingKbps = 0
        return change(next)
    }

    public fun reset() {
        kbps = 0
        pendingKbps = 0
    }

    private fun change(next: Int): Boolean {
        if (next == kbps) return false
        kbps = next
        return true
    }

    private companion object {
        const val DRAINED_MS = 200
        const val MAX_WAIT_NANOS = 5_000_000_000L
    }
}
