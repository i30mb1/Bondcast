package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/**
 * Обычная задержка пути: всё, что сверх неё, — очередь.
 *
 * Обычной считаем наименьшую за последние секунды, но не всякой верим. Когда забитая сеть стоит дольше окна, наименьшей
 * становится сама очередь, поэтому больше [update] `trustMs` за норму не берём. Исключение — далёкий сервер и спутник:
 * там полсекунды и больше бывает без всякой очереди. Их выдаёт одно из двух: меньше с начала пути не бывало ни разу,
 * или задержка стоит как вкопанная, и при этом всё доходит.
 */
internal class PathDelay {
    private class Seen(val nanos: Long, val rttMs: Int, val queueMs: Int, val drops: Int)

    private val seen = ArrayDeque<Seen>()
    private var startNanos = 0L
    private var sinceNanos = 0L
    private var lastMs = 0

    /** Когда RTT менялся в последний раз. */
    private var changedNanos = 0L

    /** Сервер ответил: libsrt показывает настоящий RTT, а не заготовку. */
    private var answered = false

    /** Линк пропал: до этого момента прежняя норма не годится, а новая ещё не видна. */
    private var unknownUntil = 0L

    /** Наименьший RTT с начала этого пути. */
    private var leastMs = 0

    /** Обычная очередь линков. Не ноль, только пока линки не привыкли к новому пути: свою норму они помнят до 20 с. */
    private var queueMs = 0

    /** Снижения подряд, после которых задержка не опустилась: значит, очередь не наша. */
    private var uselessCuts = 0
    private var delayAtCut = 0.0

    /**
     * RTT настоящий, или ждать его больше нечего. До первого ответа сервера libsrt показывает заготовку, и на далёком
     * пути буфер, в котором всё ещё летит, выглядел бы забитым.
     */
    var measured = false
        private set

    /** Обычный RTT, мс. */
    var rttMs = 0
        private set

    fun reset() {
        seen.clear()
        startNanos = 0L
        sinceNanos = 0L
        changedNanos = 0L
        answered = false
        unknownUntil = 0L
        leastMs = 0
        queueMs = 0
        uselessCuts = 0
        delayAtCut = 0.0
        measured = false
        rttMs = 0
    }

    /** Первый замер соединения: сравнивать ещё не с чем. */
    fun start(sample: AbrSample) {
        seen.clear()
        startNanos = sample.nowNanos
        changedNanos = sample.nowNanos
        answered = sample.rttMs != PLACEHOLDER_MS
        measured = answered
        lastMs = sample.rttMs
        leastMs = sample.rttMs
        rttMs = sample.rttMs
    }

    fun onLinkLost(nowNanos: Long) {
        unknownUntil = nowNanos + UNKNOWN_NANOS
    }

    fun unknown(nowNanos: Long): Boolean = nowNanos <= unknownUntil

    fun update(sample: AbrSample, trustMs: Int) {
        val now = sample.nowNanos
        if (sample.rttMs != lastMs) {
            lastMs = sample.rttMs
            changedNanos = now
        }
        if (!answered && sample.rttMs != PLACEHOLDER_MS) {
            answered = true
            leastMs = sample.rttMs
            seen.clear()
        }
        measured = answered || now - startNanos >= MEASURE_WAIT_NANOS
        seen.addLast(Seen(now, sample.rttMs, sample.linkQueueMs, sample.pktDropTotal))
        while (seen.size > 2 && now - seen.first().nanos > WINDOW_NANOS) seen.removeFirst()
        // снизили дважды, а задержка прежняя: сменился путь, и это новая норма
        val useless = uselessCuts >= USELESS_CUTS
        val stands = standsStill(now)
        if (useless || stands) {
            uselessCuts = 0
            unknownUntil = now
            queueMs = sample.linkQueueMs
            if (stands) leastMs = sample.rttMs
        }
        queueMs = min(queueMs, sample.linkQueueMs)
        leastMs = min(leastMs, sample.rttMs)
        if (unknown(now)) sinceNanos = now
        val recent = seen.minOf { if (it.nanos >= sinceNanos) it.rttMs else Int.MAX_VALUE }
        rttMs = min(recent, max(trustMs, leastMs))
    }

    /**
     * Задержка выше обычной, но не меняется, и буфер ничего не выбросил. Наша очередь так не умеет: битрейт уже снижен,
     * и она либо тает, либо растёт.
     */
    private fun standsStill(now: Long): Boolean {
        val last = seen.last()
        if (max(last.rttMs - rttMs, last.queueMs - queueMs) < STANDS_FROM_MS) return false
        val from = seen.indexOfLast { now - it.nanos >= STANDS_NANOS }
        if (from < 0 || seen[from].nanos < sinceNanos || seen[from].drops != last.drops) return false
        val recent = seen.subList(from, seen.size)
        val spread = STANDS_SPREAD_MS + last.rttMs / 20
        return recent.maxOf { it.rttMs } - recent.minOf { it.rttMs } <= spread &&
            recent.maxOf { it.queueMs } - recent.minOf { it.queueMs } <= spread
    }

    /** RTT застыл на столько: на далёком пути это ещё ничего не значит, а дольше — сеть встала. */
    fun frozen(nowNanos: Long): Boolean = nowNanos - changedNanos > rttMs * 1_000_000L + FROZEN_NANOS

    /** Сколько задержки сверх обычной, мс. */
    fun excess(sample: AbrSample): Double =
        max(if (measured) sample.rttMs - rttMs else 0, sample.linkQueueMs - queueMs).toDouble()

    /** Битрейт снизили. [standing] — очередь при этом не росла, и поток доходил целиком. */
    fun onCut(excess: Double, standing: Boolean) {
        val delay = rttMs + excess
        if (standing && delayAtCut > 0 && delay > delayAtCut * SAME) uselessCuts++
        delayAtCut = delay
    }

    fun onCalm() {
        uselessCuts = 0
    }

    private companion object {
        const val WINDOW_NANOS = 10_000_000_000L
        const val UNKNOWN_NANOS = 1_500_000_000L

        /** Начальный RTT в libsrt. */
        const val PLACEHOLDER_MS = 100
        const val MEASURE_WAIT_NANOS = 6_000_000_000L
        const val FROZEN_NANOS = 500_000_000L
        const val STANDS_NANOS = 3_000_000_000L
        const val STANDS_FROM_MS = 60
        const val STANDS_SPREAD_MS = 20
        const val USELESS_CUTS = 2
        const val SAME = 0.95
    }
}
