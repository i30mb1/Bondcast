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
 */
internal class AbrControllerWithCarefulTop(
    private val delegate: AbrController,
    private var config: AbrConfig,
) : AbrController {
    private val usualKbps get() = min(max(USUAL_KBPS, config.minKbps), config.maxKbps)

    /** Выше этого сейчас не поднимаемся. */
    private var topKbps = usualKbps
    private var lastKbps = usualKbps

    /** С какого момента битрейт стоит на [topKbps]; 0 — ещё не дошёл. */
    private var fullSince = 0L
    private var failedNanos = 0L
    private var raiseAfterNanos = 0L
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
        when {
            decision.reason.startsWith("down") -> {
                fail(before, now)
                if (before > usualKbps) return stepBack(decision, before)
            }
            decision.targetKbps < topKbps -> fullSince = 0L
            fullSince == 0L -> fullSince = now
            topKbps < config.maxKbps && now - fullSince >= CALM_NANOS && now >= raiseAfterNanos ->
                move(min(config.maxKbps, (topKbps * STEP_UP).toInt()))
        }
        return decision
    }

    override fun reset(startKbps: Int) {
        lastKbps = startKbps.coerceIn(config.minKbps, config.maxKbps)
        failedNanos = 0L
        raiseAfterNanos = 0L
        waitNanos = FIRST_WAIT_NANOS
        // автобитрейт включили посреди эфира: на этом битрейте эфир уже шёл
        move(max(usualKbps, lastKbps))
        delegate.reset(lastKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        move(topKbps.coerceIn(usualKbps, config.maxKbps))
    }

    private fun fail(kbps: Int, now: Long) {
        fullSince = 0L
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
     * Споткнулись на добавке — снижаемся так, как снизились бы с обычного битрейта: иначе после первого снижения в упавшую сеть
     * шло бы почти вдвое больше. Пропал домашний Wi-Fi — сотовая забивалась бы старым видео.
     */
    private fun stepBack(decision: AbrDecision, beforeKbps: Int): AbrDecision {
        val kbps = min(decision.targetKbps, max(config.minKbps, (usualKbps.toLong() * decision.targetKbps / beforeKbps).toInt()))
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
        const val STEP_DOWN = 0.8
        const val CALM_NANOS = 1_000_000_000L
        const val ONE_FAILURE_NANOS = 3_000_000_000L
        const val FIRST_WAIT_NANOS = 20_000_000_000L
        const val MAX_WAIT_NANOS = 300_000_000_000L
        const val FORGET_NANOS = 60_000_000_000L
    }
}
