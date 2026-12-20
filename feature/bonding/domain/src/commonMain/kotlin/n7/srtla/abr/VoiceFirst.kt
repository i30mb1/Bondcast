package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/**
 * Когда сеть не несёт и самого низкого битрейта, пропускает вперёд голос.
 *
 * Одного тонкого звука мало: очередь забита видео, и он опаздывает вместе с ним. Одной замершей картинки — тоже: полный
 * звук сам забивает такую сеть. В модели на 300 кбит/с вовремя доходит 0 % звука, с каждой мерой по отдельности 0 и 9 %, с обеими
 * около 90 %.
 *
 * Картинка замирает, а не пропадает: без кадров видео OBS молчит, а после двух секунд паузы звук в нём остаётся рваным и
 * когда видео вернулось.
 *
 * На хорошей сети не вмешивается: смотрит на отставание, только пока битрейт на дне или сеть ещё не показала, что несёт хоть
 * [PROVEN_KBPS].
 */
internal class VoiceFirst {
    private class Mark(val nanos: Long, val bytes: Long, val rttMs: Int)

    private val marks = ArrayDeque<Mark>()
    private var provenKbps = 0.0
    private var provenNanos = 0L

    private val path = PathDelay()

    /**
     * Наименьший RTT за эфир. Норма из [path] тут не годится: она помнит десять секунд, а слабая сеть забита дольше, и
     * обычным начинал выглядеть сам затор.
     */
    private var leastRttMs = 0.0
    private var answered = false
    private var lowSince = 0L
    private var quietSince = 0L

    private var still = false
    private var stillSince = 0L

    /** Отпустили картинку, хотя отставание не ушло. Снова замерла — следующая проба позже. */
    private var probedNanos = 0L
    private var probeAfter = PROBE_NANOS

    private var thin = false

    /**
     * Насколько сеть заслужила полный звук: хорошее время прибавляет, плохое отнимает вдвое. Раньше двадцать хороших секунд нужны были
     * подряд, а битрейт на ходу каждые 5–8 с на полсекунды проваливается, и 20.12.2026 сжатый звук не вернулся за восемь минут, хотя
     * картинка шла по 2 Мбит/с. Отнимай плохое столько же — сеть, хорошая лишь чуть чаще, чем плохая, копила бы нужное через провалы,
     * и звук возвращался бы на несколько секунд.
     */
    private var goodNanos = 0L
    private var lastNanos = 0L
    private var thickNanos = 0L
    private var thickAfter = THICK_NANOS

    fun reset() {
        marks.clear()
        provenKbps = 0.0
        provenNanos = 0L
        path.reset()
        leastRttMs = 0.0
        answered = false
        lowSince = 0L
        quietSince = 0L
        still = false
        stillSince = 0L
        probedNanos = 0L
        probeAfter = PROBE_NANOS
        thin = false
        goodNanos = 0L
        lastNanos = 0L
        thickNanos = 0L
        thickAfter = THICK_NANOS
    }

    /** @param goodKbps с такого битрейта сеть снова считается хорошей. */
    fun onSample(sample: AbrSample, targetKbps: Int, goodKbps: Int): Sparing {
        if (sample.sndBufferMs < 0 || sample.rttMs <= 0) return Sparing(thin, still)
        val now = sample.nowNanos
        prove(sample)
        if (path.rttMs == 0) path.start(sample)
        path.update(sample, TRUST_RTT_MS)
        if (sample.lostShare >= LOST_SHARE) path.onLinkLost(now)
        if (leastRttMs == 0.0 || !answered && sample.rttMs != PLACEHOLDER_MS) {
            answered = sample.rttMs != PLACEHOLDER_MS
            leastRttMs = sample.rttMs.toDouble()
        }
        leastRttMs = min(leastRttMs * RTT_FADE, sample.rttMs.toDouble())
        // неподтверждённое лежит в буфере не меньше RTT, даже когда всё хорошо
        val lag = (sample.sndBufferMs - min(leastRttMs, TRUST_RTT_MS.toDouble())).toInt()
        if (path.excess(sample) > QUIET_MS) quietSince = 0L else if (quietSince == 0L) quietSince = now

        if (targetKbps > LOW_KBPS) lowSince = 0L else if (lowSince == 0L) lowSince = now
        val low = lowSince != 0L && now - lowSince >= LOW_NANOS
        val unproven = provenKbps < PROVEN_KBPS && (targetKbps <= PROVEN_KBPS || quietSince == 0L)

        if (still) thaw(now, lag, sample.rttMs) else if (lag >= STILL_MS && (low || unproven)) freeze(now, low)
        // пропал линк — ещё не повод: оставшийся может тянуть эфир и с полным звуком. Не тянет — картинка замрёт сама
        if (!thin && still && now - stillSince >= THIN_AFTER_NANOS) makeThin(now)
        if (thin) {
            val step = min(now - lastNanos, SECOND)
            goodNanos = max(0L, goodNanos + if (still || targetKbps < goodKbps) -step * BAD_WEIGHT else step)
            if (goodNanos >= thickAfter) {
                thin = false
                thickNanos = now
            }
        }
        lastNanos = now
        return Sparing(thin, still)
    }

    private fun freeze(now: Long, low: Boolean) {
        // второй раз подряд и битрейт на дне — сеть и правда слабая, тонкий звук нужен сразу. Без дна это может быть
        // хорошая сеть с заминками: в темноте кодер отдаёт мало, и сеть ещё не показала, что умеет
        val again = stillSince != 0L && now - stillSince < AGAIN_NANOS
        still = true
        probeAfter = if (probedNanos != 0L && now - probedNanos < AGAIN_NANOS) min(probeAfter * 2, PROBE_MAX_NANOS) else PROBE_NANOS
        stillSince = now
        if (again && low && !thin) makeThin(now)
    }

    private fun thaw(now: Long, lag: Int, rttMs: Int) {
        // В эфир вышли уже в забитой сети, и какой RTT бывает без очереди, не видели. Пока он падает, она ещё тает: отпустим
        // раньше — сеть так и останется забитой
        if (leastRttMs > DOUBT_RTT_MS && rttMs < marks.first().rttMs - QUIET_MS) return
        if (lag > THAW_MS) {
            // на длинном пути с потерями буфер полон и без очереди: ждать, пока он опустеет, можно вечно
            if (quietSince == 0L || now - max(stillSince, quietSince) < probeAfter) return
            probedNanos = now
        }
        still = false
    }

    private fun makeThin(now: Long) {
        thin = true
        goodNanos = 0L
        // снова понадобился вскоре после возврата — в следующий раз ждём дольше, чтобы звук не прыгал туда-сюда
        thickAfter = if (thickNanos != 0L && now - thickNanos < THICK_AGAIN_NANOS) min(thickAfter * 2, THICK_MAX_NANOS) else THICK_NANOS
    }

    /** Лучшая скорость доставки за последнее время. */
    private fun prove(sample: AbrSample) {
        val now = sample.nowNanos
        val last = marks.lastOrNull()
        if (sample.lostShare >= LOST_SHARE || last != null && sample.deliveredBytesTotal < last.bytes) {
            marks.clear()
            provenKbps = 0.0
        }
        marks.addLast(Mark(now, sample.deliveredBytesTotal, sample.rttMs))
        while (marks.size > 2 && now - marks[1].nanos >= FLOW_NANOS) marks.removeFirst()
        if (marks.size < 2) return
        val from = marks.first()
        val kbps = (sample.deliveredBytesTotal - from.bytes) * 8_000_000.0 / max(MIN_FLOW_NANOS, now - from.nanos)
        if (kbps >= provenKbps || now - provenNanos > PROVEN_NANOS) {
            provenKbps = kbps
            provenNanos = now
        }
    }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val MS = 1_000_000L

        const val STILL_MS = 500
        const val THAW_MS = 300

        const val LOW_KBPS = 400
        const val LOW_NANOS = SECOND
        const val PROVEN_KBPS = 600
        const val PROVEN_NANOS = 6 * SECOND
        const val FLOW_NANOS = 2 * SECOND
        const val MIN_FLOW_NANOS = SECOND
        const val LOST_SHARE = 0.5

        const val THIN_AFTER_NANOS = 1_500 * MS
        const val AGAIN_NANOS = 10 * SECOND
        const val THICK_NANOS = 20 * SECOND
        const val BAD_WEIGHT = 2
        const val THICK_AGAIN_NANOS = 30 * SECOND
        const val THICK_MAX_NANOS = 60 * SECOND

        const val PROBE_NANOS = 2 * SECOND
        const val PROBE_MAX_NANOS = 30 * SECOND
        const val QUIET_MS = 100

        /** Обычный RTT больше этого — скорее чья-то очередь, см. [PathDelay]. */
        const val TRUST_RTT_MS = 600

        const val DOUBT_RTT_MS = 200

        /** Начальный RTT в libsrt: пока сервер не ответил, она показывает его. */
        const val PLACEHOLDER_MS = 100

        /** За минуту норма подрастает на 6 %: сменился путь — догонит. */
        const val RTT_FADE = 1.0002
    }
}
