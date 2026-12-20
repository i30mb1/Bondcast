package n7.srtla.abr

import kotlin.math.max

/**
 * Отличает заминку от узкой сети: после снижения смотрит, как быстро сеть увозит накопившуюся очередь. В эти мгновения она занята
 * целиком, и скорость доставки — её настоящая ширина. Замершая сеть разом увозит всё, узкая — не быстрее, чем и захлебнулась.
 */
internal class WideDrain {
    private val recent = ArrayDeque<AbrSample>()

    /** Снижение, после которого смотрим; 0 — не смотрим. */
    private var cutNanos = 0L
    private var losses = 0
    private var lossNanos = 0L

    fun reset() {
        recent.clear()
        cutNanos = 0L
        losses = 0
        lossNanos = 0L
    }

    fun onCut(nowNanos: Long) {
        // одна перегрузка — несколько снижений подряд
        if (cutNanos == 0L || nowNanos - cutNanos > ONE_CUT_NANOS) cutNanos = nowNanos
    }

    /** true — один раз за перегрузку: сеть увезла очередь с запасом быстрее [needKbps], значит, столько она несёт. */
    fun onSample(sample: AbrSample, needKbps: Double): Boolean {
        val now = sample.nowNanos
        if (sample.pktLossTotal > losses) lossNanos = now
        losses = sample.pktLossTotal
        recent.addLast(sample)
        while (recent.size > 2 && now - recent[1].nowNanos >= WINDOW_NANOS) recent.removeFirst()
        if (cutNanos == 0L) return false
        if (now - cutNanos > WATCH_NANOS) {
            cutNanos = 0L
            return false
        }
        val from = recent.first()
        // повтор закрыл дыру — разом подтвердилось всё, что её ждало: это не скорость сети
        if (from.nowNanos < cutNanos || lossNanos != 0L && now - lossNanos < HOLE_NANOS) return false
        val kbps = (sample.deliveredBytesTotal - from.deliveredBytesTotal) * 8_000_000.0 / max(1L, now - from.nowNanos)
        if (kbps < needKbps * SURPLUS) return false
        cutNanos = 0L
        return true
    }

    private companion object {
        const val MS = 1_000_000L
        const val WINDOW_NANOS = 350 * MS

        /** Подтверждения приходят неровно, и у сети впритык короткий замер бывает выше её ширины. */
        const val SURPLUS = 1.15
        const val ONE_CUT_NANOS = 3_000 * MS
        const val WATCH_NANOS = 5_000 * MS
        const val HOLE_NANOS = 1_500 * MS
    }
}
