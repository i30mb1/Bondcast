package n7.srtla.scheduler

/**
 * Задержка подтверждений линка для автобитрейта.
 *
 * Сглаживаем по ответам, чтобы дрожание сотовой не выглядело очередью. Но на низком битрейте ответов один-два в секунду,
 * и очередь, которой уже нет, помнилась бы ещё секунд восемь: битрейт снизили, сеть ожила, а подниматься нельзя. Поэтому
 * чем реже ответы, тем больше верим свежему — но только вниз: один поздний ответ ещё не очередь.
 */
internal class QueueDelay {
    /** 0 — ещё не измерена. */
    var nanos = 0L
        private set
    private var atNanos = 0L

    fun add(delay: Long, nowNanos: Long) {
        val rest = SMOOTHING_NANOS / (nowNanos - atNanos).coerceAtLeast(1L)
        val smoothing = if (delay < nanos) rest.coerceIn(1L, SMOOTHING.toLong()) else SMOOTHING.toLong()
        nanos = if (nanos == 0L) delay else nanos + (delay - nanos) / smoothing
        atNanos = nowNanos
    }

    fun reset() {
        nanos = 0L
        atNanos = 0L
    }

    private companion object {
        const val SMOOTHING = 4

        /** Ответ после такой тишины — уже сам по себе замер. */
        const val SMOOTHING_NANOS = 400_000_000L
    }
}
