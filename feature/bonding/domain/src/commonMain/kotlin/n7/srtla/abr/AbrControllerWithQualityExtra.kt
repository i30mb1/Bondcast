package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/**
 * Решает, когда просить у кодера больше заданного ради качества, см. [AbrDecision.qualityExtra].
 *
 * Только когда сеть с запасом: битрейт дошёл до обычного [USUAL_KBPS], а очереди нет. Ниже надбавка ничего не даёт — битрейт там и
 * так упирается в сеть, — зато автоматика думает, что шлёт 2100, а уходит 2800. На прогулке 20.12.2026 (сотовая 1–3 Мбит/с) просьба
 * росла уже с 1500, и телефон сам забивал сеть.
 *
 * Даём её по частям, а отнимаем сразу, но только вместе со снижением битрейта. Споткнулись на надбавке — вернём на ступень меньше, а
 * выше попробуем нескоро, с каждым разом вдвое позже. Но если сеть тут же увезла очередь со скоростью, которой хватило бы и на полную
 * надбавку, она не узкая, а просто замерла: всё прощаем, см. [WideDrain]. Иначе короткие заминки оставили бы хорошую сеть без
 * надбавки до конца эфира.
 *
 * Сеть без очереди, которая просто теряет пакеты, запас имеет, но до обычного битрейта почти не доходит: его роняют потери. Там
 * надбавка растёт вместе с битрейтом, с [LOSSY_FROM_KBPS].
 */
internal class AbrControllerWithQualityExtra(
    private val delegate: AbrController,
    private var config: AbrConfig,
) : AbrController {
    private val usualKbps get() = min(max(USUAL_KBPS, config.minKbps), config.maxKbps)

    private var extra = 0.0

    /** Столько сеть уже несла: возвращаем, не дожидаясь [raiseAfterNanos]. */
    private var provenExtra = 0.0
    private var lastKbps = config.maxKbps

    /** С какого момента битрейт не ниже обычного и очереди нет; 0 — не так. */
    private var fullSince = 0L
    private var steppedNanos = 0L
    private var failedNanos = 0L
    private var raiseAfterNanos = 0L
    private var waitNanos = FIRST_WAIT_NANOS

    private val drain = WideDrain()

    /** Последние снижения: из-за очереди и из-за потерь без неё. */
    private var queuedNanos = 0L
    private var lossNanos = 0L

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        if (decision.reason == "skip") return decision.copy(qualityExtra = extra)
        val now = sample.nowNanos
        val before = lastKbps
        val kbps = decision.targetKbps
        lastKbps = kbps
        val lossOnly = decision.reason.startsWith("down:loss") || decision.reason.startsWith("down:far loss")
        val queued = decision.reason.startsWith("down") && !lossOnly
        if (lossOnly) lossNanos = now
        if (drain.onSample(sample, needKbps = usualKbps * (1 + QUALITY_EXTRA_MAX) + config.extraKbps)) forgive()
        if (queued) {
            queuedNanos = now
            // выше обычного виновата не надбавка: там свой осторожный подъём, см. AbrControllerWithCarefulTop
            if (before <= usualKbps) {
                if (extra > 0) fail(now)
                drain.onCut(now)
            }
        }
        if (queued || kbps < usualKbps) fullSince = 0L else if (fullSince == 0L) fullSince = now
        if (kbps < usualKbps) {
            extra = if (lossy(now)) QUALITY_EXTRA_MAX * ((kbps - LOSSY_FROM_KBPS) / LOSSY_RANGE_KBPS).coerceIn(0.0, 1.0) else 0.0
        } else if (fullSince != 0L && now - fullSince >= CALM_NANOS) {
            raise(now)
        }
        return decision.copy(qualityExtra = extra)
    }

    override fun reset(startKbps: Int) {
        extra = 0.0
        provenExtra = 0.0
        lastKbps = startKbps
        fullSince = 0L
        steppedNanos = 0L
        failedNanos = 0L
        raiseAfterNanos = 0L
        waitNanos = FIRST_WAIT_NANOS
        queuedNanos = 0L
        lossNanos = 0L
        drain.reset()
        delegate.reset(startKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        delegate.updateConfig(config)
    }

    private fun lossy(now: Long) =
        lossNanos != 0L && now - lossNanos < LOSSY_NANOS && (queuedNanos == 0L || now - queuedNanos > NO_QUEUE_NANOS)

    private fun raise(now: Long) {
        if (now - steppedNanos < STEP_NANOS || now < raiseAfterNanos && extra >= provenExtra) return
        steppedNanos = now
        extra = min(QUALITY_EXTRA_MAX, extra + STEP)
    }

    private fun fail(now: Long) {
        val since = now - failedNanos
        // одна перегрузка — несколько снижений подряд
        if (failedNanos == 0L || since > waitNanos + FORGET_NANOS) {
            waitNanos = FIRST_WAIT_NANOS
        } else if (since >= ONE_FAILURE_NANOS) {
            waitNanos = min(waitNanos * 2, MAX_WAIT_NANOS)
        }
        failedNanos = now
        raiseAfterNanos = now + waitNanos
        // на полступени меньше: доли складываются неточно, и ровно ступень вернула бы то же самое
        provenExtra = max(0.0, extra - STEP * 1.5)
    }

    private fun forgive() {
        provenExtra = QUALITY_EXTRA_MAX
        failedNanos = 0L
        raiseAfterNanos = 0L
        waitNanos = FIRST_WAIT_NANOS
    }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val STEP = 0.1
        const val STEP_NANOS = 900_000_000L
        const val CALM_NANOS = SECOND
        const val ONE_FAILURE_NANOS = 3 * SECOND
        const val FIRST_WAIT_NANOS = 10 * SECOND
        const val MAX_WAIT_NANOS = 300 * SECOND
        const val FORGET_NANOS = 60 * SECOND
        const val LOSSY_NANOS = 10 * SECOND
        const val NO_QUEUE_NANOS = 20 * SECOND
        const val LOSSY_FROM_KBPS = 1_500
        const val LOSSY_RANGE_KBPS = 1_000.0
    }
}
