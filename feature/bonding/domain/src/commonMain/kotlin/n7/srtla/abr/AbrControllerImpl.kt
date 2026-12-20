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

        val arrivedBytes get() = sample.deliveredBytesTotal

        /** Битрейт, заданный после этого замера. */
        var targetKbps = 0

        /** Скорость доставки за [FLOW_WINDOW_NANOS] до этого замера, кбит/с. */
        var flowKbps = 0.0

        /** Задержка сверх обычной, мс. */
        var excess = 0.0
    }

    private val history = ArrayDeque<Point>()
    private val wire = WireRate(config.extraKbps)
    private var target = config.maxKbps

    private val path = PathDelay()

    /** Насколько задержка обычно выше нормы, когда всё доходит: сеть дрожит сама по себе. */
    private var wander = 0.0
    private var prevExcess = 0.0

    /** Разгон в начале эфира: растём быстро до первой перегрузки. */
    private var rampUp = false
    private var lastCutNanos = 0L
    private var lastRaiseNanos = 0L

    /** Битрейт, на котором сеть не справилась в последний раз: рядом с ним растём осторожно. */
    private var limitKbps = 0

    /** Сколько сеть везла в последнюю перегрузку, в битрейте видео. 0 — не известно. */
    private var carriedKbps = 0.0

    /**
     * Перегрузка: от первого снижения до рассосавшейся очереди. Всё это время сеть загружена полностью,
     * поэтому скорость доставки за период и есть её пропускная способность — к ней и возвращаемся.
     */
    private var episodeStart: Point? = null

    /** За перегрузку доставка хоть раз отстала от потока. Нет — значит, снизили зря, сеть просто дрогнула. */
    private var episodeLagged = false
    private var lastBackNanos = 0L

    /** Сколько раз снизили за эту перегрузку. */
    private var episodeCuts = 0

    /** Доля пропавшего линка приходит один раз: ждёт здесь, если сам замер оказался негодным. */
    private var pendingLostShare = 0.0

    private var lossFloorKbps = 0
    private var lossHighNanos = 0L
    private val hopelessLoss = HopelessLoss()

    /** Когда в последний раз теряли пачкой. */
    private var lossSeenNanos = 0L
    private var bufferHighSince = 0L

    init {
        reset(config.maxKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        wire.extraKbps = config.extraKbps
        target = target.coerceIn(config.floorKbps, config.maxKbps)
    }

    override fun reset(startKbps: Int) {
        target = startKbps.coerceIn(config.minKbps, config.maxKbps)
        history.clear()
        wire.reset()
        path.reset()
        wander = 0.0
        prevExcess = 0.0
        rampUp = target < config.maxKbps
        lastCutNanos = 0L
        lastRaiseNanos = 0L
        limitKbps = 0
        carriedKbps = 0.0
        episodeStart = null
        episodeLagged = false
        lastBackNanos = 0L
        episodeCuts = 0
        pendingLostShare = 0.0
        lossFloorKbps = 0
        lossHighNanos = 0L
        hopelessLoss.reset()
        lossSeenNanos = 0L
        bufferHighSince = 0L
    }

    override fun onSample(sample: AbrSample): AbrDecision {
        pendingLostShare = max(pendingLostShare, sample.lostShare)
        // libsrt изредка отдаёт мусорный msSndBuf (в т.ч. отрицательный), а до первого ACK — нулевой RTT
        if (sample.sndBufferMs < 0 || sample.rttMs <= 0 || sample.deliveredBytesTotal <= 0L && sample.pktDropTotal == 0) return hold("skip")
        val prev = history.lastOrNull()?.sample
        if (prev != null && pendingLostShare == 0.0 && (sample.nowNanos <= prev.nowNanos || sample.sameStatsAs(prev))) {
            return hold("skip")
        }
        // счётчик упал — это уже новое соединение
        if (prev != null && sample.deliveredBytesTotal + COUNTER_SLACK_BYTES < prev.deliveredBytesTotal) history.clear()
        val point = Point(sample)
        history.addLast(point)
        while (history.size > 2 && sample.nowNanos - history.first().nanos > MEMORY_NANOS) history.removeFirst()
        point.flowKbps = deliveredKbps(FLOW_WINDOW_NANOS)
        if (prev == null || history.size < 2) {
            path.start(sample)
            lastRaiseNanos = sample.nowNanos
            return hold("start")
        }

        val previous = target
        val reason = decide(sample, prev)
        point.targetKbps = target
        point.excess = prevExcess
        return AbrDecision(target, changed = target != previous, reason = reason)
    }

    private fun decide(sample: AbrSample, prev: AbrSample): String {
        val now = sample.nowNanos
        // Кодер на простой сцене даёт меньше заданного, в движении — больше, и ещё звук: снижать надо от настоящего
        // потока, а не от цифры в настройке. Поэтому base, delivered и всё, что в cut, — кбит/с в сети
        val flow = history.maxOf { if (now - it.nanos <= FLOW_MEMORY_NANOS) it.flowKbps else 0.0 }
        val base = if (flow > 0.0) min(wire.ofTarget(target), flow) else wire.ofTarget(target)

        val lostShare = pendingLostShare
        pendingLostShare = 0.0
        if (lostShare >= LOST_SHARE_MIN) {
            path.onLinkLost(now)
            episodeLagged = true
            return cut(base * (1 - lostShare), base, now, "link -${(lostShare * 100).roundToInt()}%", growing = false)
        }
        val bufferLimit = max(config.latencyMs, MIN_DROP_MS)
        // задержка, при которой на повтор не остаётся времени, редко бывает обычной — чаще это чья-то очередь
        path.update(sample, trustMs = bufferLimit * 6 / 10)

        val delivered = deliveredKbps(RATE_WINDOW_NANOS)
        val lagging = delivered < base * KEEPS_UP
        val excess = path.excess(sample)
        // подтверждения и без очереди приходят через RTT: столько в буфере лежит всегда
        val backlogMs = sample.sndBufferMs - path.rttMs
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

        if (!path.measured || backlogMs <= bufferLimit * 3 / 4) bufferHighSince = 0L else if (bufferHighSince == 0L) bufferHighSince = now
        val bufferHigh = bufferHighSince != 0L && now - bufferHighSince >= BUFFER_HIGH_NANOS
        val dropped = path.measured && sample.pktDropTotal > prev.pktDropTotal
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
                "rtt=${sample.rttMs}/${path.rttMs} queue=${sample.linkQueueMs}",
                maxCut = if (excess < 150) 0.65 else 0.4,
                growing = !standing,
            )
            // на нижней границе снижать нечего, и полная очередь там — не новая норма
            path.onCut(excess, standing && target < before)
            return reason
        }
        // Путь длинный: одна потеря держит подтверждения дольше, чем пакет живёт в буфере, и телефон выбрасывает то, что
        // до сервера уже дошло. Пока очереди нет и подтверждения идут, буфер и выброс там ни о чём не говорят
        val far = path.rttMs * 2 > bufferLimit && excess < high && !path.frozen(now)
        if ((bufferHigh || dropped) && !far && sinceCut >= CUT_FLAT_NANOS) {
            episodeLagged = true
            return cut(min(base * 0.8, delivered * 0.85), base, now, if (dropped) "drop" else "sndBuf=${sample.sndBufferMs}")
        }

        val calm = excess < high / 2 && !blind && (!dropped || far) && backlogMs < bufferLimit / 2
        val loss = lossShare()
        if (loss > 0) lossSeenNanos = now
        if (calm) {
            path.onCalm()
            // дыру закрыли — разом подтвердилось всё, что её ждало. Это не кодер перебирает, и снижать из-за этого глубже незачем
            if (now - lossSeenNanos >= FLOW_WINDOW_NANOS) wire.learn(history.last().flowKbps, meanTarget())
        }
        // сразу после пропажи линка потери — это его пакеты, по ним поток уже снижен
        if (loss > LOSS_HIGH && !path.unknown(now)) {
            lossHighNanos = now
            // сеть с мелкой очередью не копит задержку, а сразу теряет. Но потери бывают и не от нас, поэтому,
            // пока поток доходит целиком, из-за них одних больше чем вдвое не снижаем
            if (lossFloorKbps == 0) lossFloorKbps = (base / 2).roundToInt()
            val floor = if (lagging) wire.ofTarget(config.minKbps).roundToInt() else lossFloorKbps
            if (sinceCut >= CUT_LOSS_NANOS && base > floor) {
                episodeLagged = true
                return cut(max(base * 0.8, floor.toDouble()), base, now, "loss=${(loss * 100).roundToInt()}%", growing = false)
            }
            return "hold"
        }
        if (now - lossHighNanos >= LOSS_MEMORY_NANOS) lossFloorKbps = 0
        val lostNow = hopelessLoss.update(sample.pktLossTotal > prev.pktLossTotal, dropped, now)
        if (path.rttMs > bufferLimit) {
            if (lostNow && sinceCut >= CUT_LOSS_NANOS) return cut(base * 0.8, base, now, "far loss", growing = false)
            if (hopelessLoss.recent(now)) return "hold"
        }
        if (!calm || path.unknown(now)) return "hold"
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
            // при потерях RTT растёт и без очереди: подтверждения ждут повтора
            // замеры раз в секунду (iPhone) очередь показывают поздно: растить смелее там нельзя, шаг и так крупнее
            val care = if (now - lossSeenNanos < LOSS_MEMORY_NANOS || step >= RARE_POLL_NANOS) 1.0 else raiseCare(excess - usualExcess(now), high)
            return raise(now, step, careful = loss > LOSS_HIGH / 2, care)
        }
        return "hold"
    }

    /** Очередь рассосалась. true — битрейт вернули сразу к тому, что сеть тянет. */
    private fun restore(start: Point, sample: AbrSample): Boolean {
        // одного снижения хватило, и доставка не отставала — верим прежнему битрейту. Снижали ещё — уже только доставке
        val again = lastBackNanos != 0L && sample.nowNanos - lastBackNanos < MEMORY_NANOS
        val known = if (episodeLagged || episodeCuts > 1) {
            wire.toTarget(carriedKbps(start, again)).also { carriedKbps = it }
        } else {
            // доставка не отставала: сеть дрогнула сама или поток чуть выше её предела. Второй раз подряд — предел
            limitKbps * (if (again) RESTORE else RESTORE_FULL)
        }
        lastBackNanos = sample.nowNanos
        val next = min(known, limitKbps.toDouble()).roundToInt().coerceAtMost(config.maxKbps)
        episodeLagged = false
        if (next <= target) return false
        target = next
        return true
    }

    /**
     * Что сеть тянет, судя по перегрузке. Среднее за всё это время честно для забитой сети, но после остановки
     * оно почти ноль: сеть замерла на две секунды, поехала как раньше — а мы ползли бы снизу десять секунд.
     * Поэтому смотрим ещё, как быстро она увезла накопившуюся очередь: в этот момент она занята целиком. Только
     * после последнего снижения: до него сеть могла быть шире, чем теперь.
     */
    private fun carriedKbps(start: Point, again: Boolean): Double {
        val last = history.last()
        val mean = (last.arrivedBytes - start.arrivedBytes) * 8_000_000.0 / max(last.nanos - start.nanos, 1)
        var best = 0.0
        var to = 0
        for (from in history.indices) {
            val first = history[from]
            if (first.nanos < max(start.nanos, lastCutNanos) || last.nanos - first.nanos > DRAIN_NANOS) continue
            while (to < history.size && history[to].nanos - first.nanos < DRAIN_WINDOW_NANOS) to++
            if (to == history.size) break
            best = max(best, (history[to].arrivedBytes - first.arrivedBytes) * 8_000_000.0 / (history[to].nanos - first.nanos))
        }
        // замирает раз за разом — до следующей остановки надо успеть разгрузиться, берём с запасом
        return max(mean * RESTORE, best * if (again) DRAIN_SHARE_AGAIN else DRAIN_SHARE)
    }

    private fun cut(kbps: Double, base: Double, now: Long, why: String, maxCut: Double = 0.4, growing: Boolean = true): String {
        if (episodeStart == null) {
            episodeStart = history.last()
            // цель, до которой кодер на простой сцене не доходил, сетью не проверена
            limitKbps = if (base < wire.ofTarget(target) * 0.75) wire.toTarget(base).roundToInt() else target
            episodeCuts = 0
        }
        episodeCuts++
        rampUp = false
        lastCutNanos = now
        lastRaiseNanos = now
        // одному замеру скорости целиком не верим: он короткий и может попасть на паузу в подтверждениях
        // ниже минимума — только пока сеть не тянет и его, то есть очередь растёт. Не везёт совсем ничего — это ещё и не
        // слабая сеть, а остановка: отпустит и увезёт всё сразу, и за рывок на секунду-другую качеством платить незачем
        // То же, когда рядом есть свободная сеть: через секунду поток будет уже там
        val passing = history.last().sample.freeLink || deliveredKbps(RATE_WINDOW_NANOS) < STOPPED_KBPS
        val wait = if (passing) BELOW_MIN_PASSING_NANOS else BELOW_MIN_AFTER_NANOS
        val lowest = if (growing && now - (episodeStart?.nanos ?: now) >= wait) config.floorKbps else config.minKbps
        val next = min(target, wire.toTarget(max(kbps, base * maxCut)).roundToInt())
        target = max(next, min(lowest, target)).coerceAtMost(config.maxKbps)
        return "down:$why"
    }

    private fun raise(now: Long, sampleStep: Long, careful: Boolean, care: Double): String {
        val nearLimit = limitKbps > 0 && target > limitKbps * 0.85 && target < limitKbps * 1.1
        val share = when {
            // ниже минимума картинка плохая: не задерживаемся
            target < config.minKbps && target > limitKbps * 0.7 -> 0.05
            target < config.minKbps -> 0.2
            careful || nearLimit -> 0.02
            rampUp -> 0.25
            // столько сеть везла в перегрузку: может, шире она так и не стала
            target in (carriedKbps * 0.7).toInt()..(carriedKbps * 1.3).toInt() -> 0.07
            // недавно сеть несла вдвое больше, и очереди нет: ползти к этому незачем
            target < limitKbps * 0.5 -> 0.14
            else -> 0.10
        }
        // опрашивают реже — шаг крупнее, чтобы скорость подъёма была той же
        val times = (sampleStep.toDouble() / RAISE_NANOS).coerceIn(1.0, 3.0)
        target = min(config.maxKbps, target + (max(minOf(MIN_STEP_KBPS.toDouble(), target * 0.1), target * share * times) * care).roundToInt())
        lastRaiseNanos = now
        return if (rampUp) "ramp" else "up"
    }

    private fun hold(reason: String) = AbrDecision(target, changed = false, reason = reason)

    /** Ту же статистику прочитали второй раз: на iOS она обновляется по своему таймеру. */
    private fun AbrSample.sameStatsAs(other: AbrSample) = deliveredBytesTotal == other.deliveredBytesTotal &&
        rttMs == other.rttMs && sndBufferMs == other.sndBufferMs && pktLossTotal == other.pktLossTotal

    /** Какой битрейт был задан, пока копился свежий [Point.flowKbps]. */
    private fun meanTarget(): Double {
        val from = history.last().nanos - FLOW_WINDOW_NANOS
        val points = history.filter { it.nanos >= from && it.targetKbps > 0 }
        return if (points.isEmpty()) target.toDouble() else points.map { it.targetKbps }.average()
    }

    private fun pointBefore(window: Long): Point {
        val now = history.last().nanos
        return history.lastOrNull { now - it.nanos >= window } ?: history.first()
    }

    private fun deliveredKbps(window: Long): Double {
        val from = pointBefore(window)
        val last = history.last()
        val nanos = last.nanos - from.nanos
        if (nanos <= 0) return 0.0
        return max(0L, last.arrivedBytes - from.arrivedBytes) * 8_000_000.0 / nanos
    }

    /** Дрожащая сеть задержку сверх обычной показывает всегда, а своя очередь после каждого снижения тает. */
    private fun usualExcess(now: Long): Double =
        history.minOf { if (it === history.last() || now - it.nanos > USUAL_WINDOW_NANOS) Double.MAX_VALUE else it.excess }

    private fun lossShare(): Double {
        val from = pointBefore(LOSS_WINDOW_NANOS)
        val last = history.last()
        val lost = last.sample.pktLossTotal - from.sample.pktLossTotal
        val arrived = (last.arrivedBytes - from.arrivedBytes).coerceAtLeast(0L) / PACKET_BYTES
        return if (lost < LOSS_MIN_PACKETS) 0.0 else lost.toDouble() / (lost + arrived)
    }

    private companion object {
        const val MS = 1_000_000L
        const val MEMORY_NANOS = 10_000 * MS
        const val RATE_WINDOW_NANOS = 550 * MS

        /** Период ключевых кадров: за меньшее окно поток скачет вместе с ними. */
        const val FLOW_WINDOW_NANOS = 1_950 * MS
        const val FLOW_MEMORY_NANOS = 4_000 * MS
        const val LOSS_WINDOW_NANOS = 950 * MS
        const val USUAL_WINDOW_NANOS = 5_000 * MS
        const val LOSS_MEMORY_NANOS = 5_000 * MS
        const val RARE_POLL_NANOS = 500 * MS
        const val BUFFER_HIGH_NANOS = 350 * MS
        const val CUT_RISING_NANOS = 150 * MS
        const val CUT_FLAT_NANOS = 600 * MS
        const val CUT_LOSS_NANOS = 1_000 * MS
        const val HOLD_AFTER_CUT_NANOS = 1_000 * MS
        const val RAISE_NANOS = 390 * MS
        const val DRAIN_NANOS = 3_000 * MS
        const val DRAIN_WINDOW_NANOS = 500 * MS
        const val DRAIN_SHARE = 0.8
        const val DRAIN_SHARE_AGAIN = 0.6
        const val BELOW_MIN_AFTER_NANOS = 600 * MS
        const val BELOW_MIN_PASSING_NANOS = 2_500 * MS
        const val STOPPED_KBPS = 50.0

        const val HIGH_EXCESS_MS = 60

        /** Раньше этого libsrt пакеты из буфера не выбрасывает, какой бы малой ни была задержка. */
        const val MIN_DROP_MS = 1_000
        const val WANDER_WEIGHT = 1.5
        const val WANDER_GAIN = 0.05
        const val RISING = 1.05
        const val FALLING = 0.95
        const val KEEPS_UP = 0.8
        const val RESTORE = 0.85
        const val RESTORE_FULL = 0.95
        const val LOST_SHARE_MIN = 0.2
        const val MIN_STEP_KBPS = 50
        const val LOSS_HIGH = 0.1
        const val LOSS_MIN_PACKETS = 10
        const val COUNTER_SLACK_BYTES = 1_000_000L
    }
}
