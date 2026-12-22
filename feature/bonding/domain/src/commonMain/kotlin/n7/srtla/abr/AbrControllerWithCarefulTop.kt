package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/** Обычный битрейт автоматики, кбит/с: до 20.12.2026 он же был и потолком. На нём проверены и прогулка, и модели. */
internal const val USUAL_KBPS = 4_500

/**
 * Битрейт выше [USUAL_KBPS] — добавка к качеству, а не необходимость: берём её, только пока сеть спокойна. Замершая картинка
 * заметнее, чем лишняя пара мегабит.
 *
 * До обычного битрейта ничего не меняет. Двадцать секунд спокойствия — и дальше поднимаемся мелкими шагами. Сеть не справилась —
 * возвращаемся ниже того места, где споткнулись, и следующую попытку делаем нескоро, с каждым разом всё позже. Сеть, которая
 * обычного битрейта не тянет или то и дело замирает, до добавки не доходит, и эфир там идёт, как шёл.
 *
 * Добавка, которой не пользуются, снимается: на простой сцене кодер даёт полтора мегабита, и просевшей за это время сети не
 * видно. Оставь потолок наверху — со сложной сценой кодер разом прыгнул бы на десять.
 *
 * Сразу после срыва поток мал из-за самой цели, и от простой сцены это не отличить. Потолок тогда тоже снимаем, но, как только
 * поток дорастёт до обычного, возвращаем туда, где сеть уже держала, без паузы: 22.12.2026 после каждого срыва эфир до пяти минут
 * шёл на 4500 вместо 6400. Пауза — только для того, что выше.
 */
internal class AbrControllerWithCarefulTop(
    private val delegate: AbrController,
    private var config: AbrConfig,
) : AbrController {
    private val usualKbps get() = min(max(USUAL_KBPS, config.minKbps), config.maxKbps)

    /** Выше этого сейчас не поднимаемся. */
    private var topKbps = usualKbps
    private var lastKbps = usualKbps

    /** До какого верха сеть уже дотягивалась, пока сцена не стала простой; 0 — не известно. */
    private var knownTopKbps = 0
    private val flow = RecentFlow(UNUSED_NANOS)

    /** С какого момента битрейт стоит на [topKbps]; 0 — ещё не дошёл. */
    private var fullSince = 0L
    private var failedNanos = 0L
    private var raiseAfterNanos = 0L

    /** Раньше этого не возвращаемся и к [knownTopKbps]. */
    private var returnAfterNanos = 0L
    private var waitNanos = FIRST_WAIT_NANOS

    init {
        reset(config.maxKbps)
    }

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        if (decision.reason == "skip") return decision
        val now = sample.nowNanos
        if (raiseAfterNanos == 0L) raiseAfterNanos = now + FIRST_WAIT_NANOS
        val before = lastKbps
        lastKbps = decision.targetKbps
        if (decision.reason.startsWith("down")) {
            fullSince = 0L
            knownTopKbps = 0
            // мало дошло из-за затора, а не из-за сцены
            flow.reset()
            if (before > usualKbps) {
                fail(before, now)
                return stepBack(decision, before)
            }
            // споткнулись не на добавке: сеть слабая сейчас, но о том, потянет ли она добавку потом, это ничего не говорит
            returnAfterNanos = now + FIRST_WAIT_NANOS
            raiseAfterNanos = max(raiseAfterNanos, returnAfterNanos)
            return decision
        }
        val unused = flow.onSample(sample)?.let { it < usualKbps * UNUSED_SHARE } == true
        when {
            unused && topKbps > usualKbps -> {
                knownTopKbps = topKbps
                move(usualKbps)
                lastKbps = min(decision.targetKbps, topKbps)
                return AbrDecision(lastKbps, changed = lastKbps != before, reason = "easy")
            }
            decision.targetKbps < topKbps -> fullSince = 0L
            fullSince == 0L -> fullSince = now
            unused || topKbps >= config.maxKbps || now - fullSince < CALM_NANOS -> Unit
            now >= raiseAfterNanos -> move(min(config.maxKbps, (topKbps * if (topKbps < knownTopKbps) STEP_AGAIN else STEP_UP).toInt()))
            topKbps < knownTopKbps && now >= returnAfterNanos -> move(min(min(config.maxKbps, knownTopKbps), (topKbps * STEP_AGAIN).toInt()))
        }
        return decision
    }

    override fun reset(startKbps: Int) {
        lastKbps = startKbps.coerceIn(config.minKbps, config.maxKbps)
        failedNanos = 0L
        raiseAfterNanos = 0L
        returnAfterNanos = 0L
        waitNanos = FIRST_WAIT_NANOS
        knownTopKbps = 0
        flow.reset()
        // автобитрейт включили посреди эфира: на этом битрейте эфир уже шёл
        move(max(usualKbps, lastKbps))
        delegate.reset(lastKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        move(topKbps.coerceIn(usualKbps, config.maxKbps))
    }

    private fun fail(kbps: Int, now: Long) {
        val sinceFailed = now - failedNanos
        val first = failedNanos == 0L
        failedNanos = now
        // одна перегрузка — несколько снижений подряд
        if (first || sinceFailed >= ONE_FAILURE_NANOS) {
            waitNanos = if (first || sinceFailed > waitNanos + FORGET_NANOS) FIRST_WAIT_NANOS else min(waitNanos * 2, MAX_WAIT_NANOS)
            if (topKbps > usualKbps) move(max(usualKbps, (min(kbps, topKbps) * STEP_DOWN).toInt()))
        }
        raiseAfterNanos = now + waitNanos
    }

    /**
     * Споткнулись на добавке — снижаемся так, как снизились бы с обычного битрейта, а если растёт очередь — ещё вдвое глубже: пока
     * её замечали, в сеть ушло почти вдвое больше. Рухнула сотовая — она забивалась бы старым видео. Сеть только дрогнула — за
     * пару секунд битрейт вернётся. Линк пропал с известной долей или просто теряются пакеты — очереди нет, глубже незачем.
     */
    private fun stepBack(decision: AbrDecision, beforeKbps: Int): AbrDecision {
        val queued = !decision.reason.startsWith("down:link") && !decision.reason.startsWith("down:loss")
        val share = if (queued) decision.targetKbps / 2 else decision.targetKbps
        val kbps = min(decision.targetKbps, max(config.minKbps, (usualKbps.toLong() * share / beforeKbps).toInt()))
        delegate.updateConfig(config.copy(maxKbps = max(kbps, config.minKbps)))
        delegate.updateConfig(config.copy(maxKbps = topKbps))
        lastKbps = kbps
        return decision.copy(targetKbps = kbps)
    }

    private fun move(kbps: Int) {
        topKbps = kbps
        fullSince = 0L
        delegate.updateConfig(config.copy(maxKbps = kbps))
    }

    private companion object {
        const val STEP_UP = 1.05

        /** Сюда недавно уже поднимались без заминок, мешала только простая сцена. */
        const val STEP_AGAIN = 1.1
        const val STEP_DOWN = 0.8
        const val UNUSED_SHARE = 0.8
        const val UNUSED_NANOS = 4_000_000_000L
        const val CALM_NANOS = 1_000_000_000L
        const val ONE_FAILURE_NANOS = 3_000_000_000L
        const val FIRST_WAIT_NANOS = 20_000_000_000L
        const val MAX_WAIT_NANOS = 300_000_000_000L
        const val FORGET_NANOS = 60_000_000_000L
    }
}

/** Сколько сеть принимала в среднем за последние [windowNanos], кбит/с вместе со звуком. */
private class RecentFlow(private val windowNanos: Long) {
    private val history = ArrayDeque<AbrSample>()

    /** null — замеров ещё мало. */
    fun onSample(sample: AbrSample): Double? {
        if (history.isNotEmpty() && sample.deliveredBytesTotal < history.last().deliveredBytesTotal) history.clear()
        history.addLast(sample)
        while (history.size > 2 && sample.nowNanos - history[1].nowNanos >= windowNanos) history.removeFirst()
        val first = history.first()
        val nanos = sample.nowNanos - first.nowNanos
        return if (nanos < windowNanos) null else (sample.deliveredBytesTotal - first.deliveredBytesTotal) * 8_000_000.0 / nanos
    }

    fun reset() = history.clear()
}
