package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Битрейт по задержке сети. Рассчитан на опрос раз в 200 мс, терпит и раз в секунду (iOS).
 *
 * Перегрузку видно по росту задержки: RTT соединения или очереди в линках бондинга, через 0,2–0,4 с после
 * сужения сети. Буфер отправки для этого не годится: подтверждения ждут самый медленный линк и каждый
 * потерянный пакет, и буфер скачет до секунды без всякой перегрузки. Он остался аварийным признаком.
 *
 * Снижаем не шагами, а сразу до скорости, с которой сеть на самом деле доставляет: пока очередь
 * растёт, эта скорость и есть пропускная способность.
 */
internal class AbrControllerImpl(private var config: AbrConfig) : AbrController {

    private class Point(val sample: AbrSample) {
        val nanos get() = sample.nowNanos

        /** Скорость доставки за [FLOW_WINDOW_NANOS] до этого замера, кбит/с. */
        var flowKbps = 0.0
    }

    private val history = ArrayDeque<Point>()
    private var target = config.maxKbps

    /** Обычный RTT: минимум за окно, но не раньше [normSinceNanos]. */
    private var rttNorm = 0
    private var normSinceNanos = 0L

    /** Обычная очередь линков. Не ноль, только пока линки не привыкли к новому пути: свою норму они помнят до 20 с. */
    private var queueNorm = 0

    /** Линк пропал: до этого момента прежняя норма RTT не годится, а новая ещё не видна. */
    private var normUnknownUntil = 0L

    /** Насколько задержка обычно выше нормы, когда всё доходит: сеть дрожит сама по себе. */
    private var wander = 0.0
    private var prevExcess = 0.0

    /** Разгон в начале эфира: растём быстро до первой перегрузки. */
    private var rampUp = false
    private var lastCutNanos = 0L
    private var lastRaiseNanos = 0L

    /** Битрейт, на котором сеть не справилась в последний раз: рядом с ним растём осторожно. */
    private var limitKbps = 0

    /**
     * Перегрузка: от первого снижения до рассосавшейся очереди. Всё это время сеть загружена полностью,
     * поэтому скорость доставки за период и есть её пропускная способность — к ней и возвращаемся.
     */
    private var episodeStart: Point? = null

    /** За перегрузку доставка хоть раз отстала от потока. Нет — значит, снизили зря, сеть просто дрогнула. */
    private var episodeLagged = false
    private var lastBackNanos = 0L

    /** Снижения подряд, после которых RTT не опустился: значит, очередь не наша. */
    private var uselessCuts = 0
    private var delayAtCut = 0.0

    /** Сколько раз снизили за эту перегрузку. */
    private var episodeCuts = 0

    /** Доля пропавшего линка приходит один раз: ждёт здесь, если сам замер оказался негодным. */
    private var pendingLostShare = 0.0

    private var lossFloorKbps = 0
    private var lossHighNanos = 0L
    private var bufferHighSince = 0L

    init {
        reset(config.maxKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        target = target.coerceIn(config.minKbps, config.maxKbps)
    }

    override fun reset(startKbps: Int) {
        target = startKbps.coerceIn(config.minKbps, config.maxKbps)
        history.clear()
        rttNorm = 0
        normSinceNanos = 0L
        normUnknownUntil = 0L
        wander = 0.0
        prevExcess = 0.0
        rampUp = target < config.maxKbps
        lastCutNanos = 0L
        lastRaiseNanos = 0L
        limitKbps = 0
        episodeStart = null
        episodeLagged = false
        lastBackNanos = 0L
        uselessCuts = 0
        delayAtCut = 0.0
        episodeCuts = 0
        pendingLostShare = 0.0
        queueNorm = 0
        lossFloorKbps = 0
        lossHighNanos = 0L
        bufferHighSince = 0L
    }

    override fun onSample(sample: AbrSample): AbrDecision {
        pendingLostShare = max(pendingLostShare, sample.lostShare)
        // libsrt изредка отдаёт мусорный msSndBuf (в т.ч. отрицательный), а до первого ACK — нулевой RTT
        if (sample.sndBufferMs < 0 || sample.rttMs <= 0 || sample.deliveredBytesTotal <= 0L) return hold("skip")
        val prev = history.lastOrNull()?.sample
        if (prev != null && pendingLostShare == 0.0 && (sample.nowNanos <= prev.nowNanos || sample.sameStatsAs(prev))) {
            return hold("skip")
        }
        // счётчик упал — это уже новое соединение
        if (prev != null && sample.deliveredBytesTotal + COUNTER_SLACK_BYTES < prev.deliveredBytesTotal) history.clear()
        val point = Point(sample)
        history.addLast(point)
        while (history.size > 2 && sample.nowNanos - history.first().nanos > NORM_WINDOW_NANOS) history.removeFirst()
        point.flowKbps = deliveredKbps(FLOW_WINDOW_NANOS)
        if (prev == null || history.size < 2) {
            rttNorm = sample.rttMs
            lastRaiseNanos = sample.nowNanos
            return hold("start")
        }

        val previous = target
        val reason = decide(sample, prev)
        return AbrDecision(target, changed = target != previous, reason = reason)
    }

    private fun decide(sample: AbrSample, prev: AbrSample): String {
        val now = sample.nowNanos
        // Кодер на простой сцене даёт меньше заданного: снижать надо от настоящего потока, а не от цифры в настройке
        val flow = history.maxOf { if (now - it.nanos <= FLOW_MEMORY_NANOS) it.flowKbps else 0.0 }
        val base = if (flow > 0.0) min(target.toDouble(), flow) else target.toDouble()

        val lostShare = pendingLostShare
        pendingLostShare = 0.0
        if (lostShare >= LOST_SHARE_MIN) {
            normUnknownUntil = now + NORM_UNKNOWN_NANOS
            episodeLagged = true
            return cut(base * (1 - lostShare), base, now, "link -${(lostShare * 100).roundToInt()}%")
        }
        updateNorm(sample)

        val delivered = deliveredKbps(RATE_WINDOW_NANOS)
        val lagging = delivered < base * KEEPS_UP
        val rttExcess = (sample.rttMs - rttNorm).toDouble()
        val excess = max(rttExcess, (sample.linkQueueMs - queueNorm).toDouble())
        val bufferLimit = max(config.latencyMs, MIN_DROP_MS)
        val tolerable = bufferLimit / 4.0
        val high = min(HIGH_EXCESS_MS + WANDER_WEIGHT * wander, tolerable)

        // подтверждения встали на потерянном пакете: RTT застыл, а буфер растёт так же быстро, как идёт время
        val step = now - prev.nowNanos
        val blind = sample.rttMs == prev.rttMs && (sample.sndBufferMs - prev.sndBufferMs) * MS > step * 7 / 10
        val rising = excess > prevExcess * RISING && excess > prevExcess + 1
        val falling = excess < prevExcess * FALLING
        // учимся и на высоких замерах, если при них всё доходит: иначе одиночные скачки так и останутся «перегрузкой».
        // Своя очередь порог тоже поднимает, но не выше четверти задержки, а дальше видна по отставшей доставке
        if (!lagging) wander += (min(excess, tolerable) - wander) * WANDER_GAIN
        // один высокий замер бывает и у свободной сети; при редком опросе ждать второго некогда
        val confirmed = lagging || prevExcess >= high || step >= RARE_POLL_NANOS
        prevExcess = excess

        if (sample.sndBufferMs <= bufferLimit * 3 / 4) bufferHighSince = 0L else if (bufferHighSince == 0L) bufferHighSince = now
        val bufferHigh = bufferHighSince != 0L && now - bufferHighSince >= BUFFER_HIGH_NANOS
        val dropped = sample.pktDropTotal > prev.pktDropTotal
        val sinceCut = now - lastCutNanos

        if (excess >= high && confirmed && !falling && sinceCut >= (if (rising || blind) CUT_RISING_NANOS else CUT_FLAT_NANOS)) {
            episodeLagged = episodeLagged || lagging
            val standing = !lagging && !rising && !blind
            // чем длиннее очередь, тем сильнее недогружаем сеть, чтобы она рассосалась до выброса пакетов
            val drain = when {
                standing -> 0.85
                excess < 150 -> 0.9
                excess < 300 -> 0.7
                else -> 0.5
            }
            val before = target
            val reason = cut(
                min(base * 0.9, delivered * drain),
                base,
                now,
                "rtt=${sample.rttMs}/$rttNorm queue=${sample.linkQueueMs}",
                maxCut = if (excess < 150) 0.65 else 0.4,
            )
            // на нижней границе снижать нечего, и полная очередь там — не новая норма
            val delay = rttNorm + excess
            if (standing && target < before && delayAtCut > 0 && delay > delayAtCut * FALLING) uselessCuts++
            delayAtCut = delay
            return reason
        }
        if ((bufferHigh || dropped) && sinceCut >= CUT_FLAT_NANOS) {
            episodeLagged = true
            return cut(min(base * 0.8, delivered * 0.85), base, now, if (dropped) "drop" else "sndBuf=${sample.sndBufferMs}")
        }

        val calm = excess < high / 2 && !blind && !dropped && sample.sndBufferMs < bufferLimit / 2
        if (calm) uselessCuts = 0
        val loss = lossShare()
        // сразу после пропажи линка потери — это его пакеты, по ним поток уже снижен
        if (loss > LOSS_HIGH && now > normUnknownUntil) {
            lossHighNanos = now
            // сеть с мелкой очередью не копит задержку, а сразу теряет. Но потери бывают и не от нас, поэтому,
            // пока поток доходит целиком, из-за них одних больше чем вдвое не снижаем
            if (lossFloorKbps == 0) lossFloorKbps = (base / 2).roundToInt()
            val floor = if (lagging) config.minKbps else lossFloorKbps
            if (sinceCut >= CUT_LOSS_NANOS && base > floor) {
                episodeLagged = true
                return cut(max(base * 0.8, floor.toDouble()), base, now, "loss=${(loss * 100).roundToInt()}%")
            }
            return "hold"
        }
        if (now - lossHighNanos >= LOSS_MEMORY_NANOS) lossFloorKbps = 0
        if (!calm || now <= normUnknownUntil) return "hold"
        episodeStart?.let { start ->
            if (rising) return "hold"
            episodeStart = null
            if (restore(start, sample)) {
                lastRaiseNanos = now
                return "back"
            }
        }
        if (target < config.maxKbps && sinceCut >= HOLD_AFTER_CUT_NANOS && now - lastRaiseNanos >= RAISE_NANOS) {
            // потери высокие, но ещё терпимые: повторы их закрывают, пробуем подниматься мелко
            return raise(now, step, careful = loss > LOSS_HIGH / 2)
        }
        return "hold"
    }

    private fun updateNorm(sample: AbrSample) {
        // снизили дважды, а задержка не опустилась: сменился путь, и это новая норма
        if (uselessCuts >= USELESS_CUTS) {
            uselessCuts = 0
            normUnknownUntil = sample.nowNanos
            queueNorm = sample.linkQueueMs
        }
        queueNorm = min(queueNorm, sample.linkQueueMs)
        if (sample.nowNanos <= normUnknownUntil) normSinceNanos = sample.nowNanos
        val seen = history.minOf { if (it.nanos >= normSinceNanos) it.sample.rttMs else Int.MAX_VALUE }
        // задержка, при которой на повтор не остаётся времени, нормой не бывает — это чья-то очередь
        rttNorm = min(seen, max(config.latencyMs, MIN_DROP_MS) * 6 / 10)
    }

    /** Очередь рассосалась. true — битрейт вернули сразу к тому, что сеть тянет. */
    private fun restore(start: Point, sample: AbrSample): Boolean {
        // одного снижения хватило, и доставка не отставала — верим прежнему битрейту. Снижали ещё — уже только доставке
        val known = if (episodeLagged || episodeCuts > 1) {
            val dropped = (sample.pktDropTotal - start.sample.pktDropTotal).coerceAtLeast(0)
            val bytes = sample.deliveredBytesTotal - start.sample.deliveredBytesTotal - dropped * PACKET_BYTES
            RESTORE * max(0L, bytes) * 8_000_000.0 / (sample.nowNanos - start.nanos)
        } else {
            // доставка не отставала: сеть дрогнула сама или поток чуть выше её предела. Второй раз подряд — предел
            limitKbps * (if (lastBackNanos != 0L && sample.nowNanos - lastBackNanos < NORM_WINDOW_NANOS) RESTORE else RESTORE_FULL)
        }
        lastBackNanos = sample.nowNanos
        val next = min(known, limitKbps.toDouble()).roundToInt().coerceAtMost(config.maxKbps)
        episodeLagged = false
        if (next <= target) return false
        target = next
        return true
    }

    private fun cut(kbps: Double, base: Double, now: Long, why: String, maxCut: Double = 0.4): String {
        if (episodeStart == null) {
            episodeStart = history.last()
            // цель, до которой кодер на простой сцене не доходил, сетью не проверена
            limitKbps = if (base < target * 0.75) base.roundToInt() else target
            episodeCuts = 0
        }
        episodeCuts++
        rampUp = false
        lastCutNanos = now
        lastRaiseNanos = now
        // одному замеру скорости целиком не верим: он короткий и может попасть на паузу в подтверждениях
        target = min(target, max(kbps, base * maxCut).roundToInt()).coerceIn(config.minKbps, config.maxKbps)
        return "down:$why"
    }

    private fun raise(now: Long, sampleStep: Long, careful: Boolean): String {
        val nearLimit = limitKbps > 0 && target > limitKbps * 0.85 && target < limitKbps * 1.1
        val share = when {
            careful || nearLimit -> 0.02
            rampUp -> 0.25
            else -> 0.07
        }
        // опрашивают реже — шаг крупнее, чтобы скорость подъёма была той же
        val times = (sampleStep.toDouble() / RAISE_NANOS).coerceIn(1.0, 3.0)
        target = min(config.maxKbps, target + max(MIN_STEP_KBPS.toDouble(), target * share * times).roundToInt())
        lastRaiseNanos = now
        return if (rampUp) "ramp" else "up"
    }

    private fun hold(reason: String) = AbrDecision(target, changed = false, reason = reason)

    /** Ту же статистику прочитали второй раз: на iOS она обновляется по своему таймеру. */
    private fun AbrSample.sameStatsAs(other: AbrSample) = deliveredBytesTotal == other.deliveredBytesTotal &&
        rttMs == other.rttMs && sndBufferMs == other.sndBufferMs && pktLossTotal == other.pktLossTotal

    private fun pointBefore(window: Long): Point {
        val now = history.last().nanos
        return history.lastOrNull { now - it.nanos >= window } ?: history.first()
    }

    private fun deliveredKbps(window: Long): Double {
        val from = pointBefore(window)
        val last = history.last()
        val nanos = last.nanos - from.nanos
        if (nanos <= 0) return 0.0
        return max(0L, last.sample.deliveredBytesTotal - from.sample.deliveredBytesTotal) * 8_000_000.0 / nanos
    }

    private fun lossShare(): Double {
        val from = pointBefore(LOSS_WINDOW_NANOS).sample
        val last = history.last().sample
        val lost = (last.pktLossTotal - from.pktLossTotal).coerceAtLeast(0)
        val arrived = (last.deliveredBytesTotal - from.deliveredBytesTotal).coerceAtLeast(0L) / PACKET_BYTES
        return if (lost < LOSS_MIN_PACKETS) 0.0 else lost.toDouble() / (lost + arrived)
    }

    private companion object {
        const val MS = 1_000_000L
        const val NORM_WINDOW_NANOS = 10_000 * MS
        const val RATE_WINDOW_NANOS = 550 * MS

        /** Период ключевых кадров: за меньшее окно поток скачет вместе с ними. */
        const val FLOW_WINDOW_NANOS = 1_950 * MS
        const val FLOW_MEMORY_NANOS = 4_000 * MS
        const val LOSS_WINDOW_NANOS = 950 * MS
        const val LOSS_MEMORY_NANOS = 5_000 * MS
        const val RARE_POLL_NANOS = 500 * MS
        const val BUFFER_HIGH_NANOS = 350 * MS
        const val CUT_RISING_NANOS = 150 * MS
        const val CUT_FLAT_NANOS = 600 * MS
        const val CUT_LOSS_NANOS = 1_000 * MS
        const val HOLD_AFTER_CUT_NANOS = 1_000 * MS
        const val RAISE_NANOS = 390 * MS
        const val NORM_UNKNOWN_NANOS = 1_500 * MS

        const val HIGH_EXCESS_MS = 60

        /** Раньше этого libsrt пакеты из буфера не выбрасывает, какой бы малой ни была задержка. */
        const val MIN_DROP_MS = 1_000
        const val WANDER_WEIGHT = 1.5
        const val WANDER_GAIN = 0.05
        const val RISING = 1.05
        const val FALLING = 0.95
        const val KEEPS_UP = 0.8
        const val USELESS_CUTS = 2
        const val RESTORE = 0.85
        const val RESTORE_FULL = 0.95
        const val LOST_SHARE_MIN = 0.2
        const val MIN_STEP_KBPS = 50
        const val LOSS_HIGH = 0.1
        const val LOSS_MIN_PACKETS = 10
        const val PACKET_BYTES = 1_360L
        const val COUNTER_SLACK_BYTES = 1_000_000L
    }
}
