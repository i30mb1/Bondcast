package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/**
 * Темп, который разрешаем libsrt (INPUTBW), в кбит/с потока.
 *
 * Повышаем сразу, а снижаем, только когда буфер отправки опустел. Битрейт падает как раз тогда, когда в
 * буфере лежат потерянные и неотправленные пакеты: урежь темп вместе с ним — и повторы не успеют до срока.
 *
 * Пробкой темп быть не должен. Кодер перебирает в полтора раза, темп «по битрейту» оказывается ниже потока, и
 * буфер стоит полным при пустой сети: на прогулке 19.12.2026 так выбросили 12 секунд видео при RTT 70 мс.
 * Поэтому, пока буфер полон, а сеть свободна, темп растёт.
 *
 * Растёт он от настоящего потока, а не от заданного битрейта. 20.12.2026 кодер при заданных 150 кбит/с выдавал мегабиты, и
 * даже вчетверо поднятый темп был меньше: буфер не пустел, из-за полного буфера битрейт стоял на дне, и так пять минут.
 *
 * Битрейт рухнул с высокого — первую секунду темп не поднимаем и снижаем вместе с битрейтом: сеть уже другая, в буфере мегабиты
 * прежнего качества, и, разогнав темп, мы забили бы ими то, что осталось.
 */
public class SendPace {
    private var pendingKbps = 0
    private var pendingSinceNanos = 0L

    /** Темп по заданному битрейту и поднятый по настоящему потоку кодера, чтобы опустошить буфер; 0 — не поднят. */
    private var plainKbps = 0
    private var boostedKbps = 0

    /** Темп чуть ниже того, на котором сеть забилась в этот же затор; 0 — ещё не забивалась. */
    private var limitKbps = 0
    private var boostedAtNanos = 0L
    private var crashUntilNanos = 0L

    private val rttNorm = RttNorm()

    public var kbps: Int = 0
        private set

    /** Новый битрейт кодера. true — темп сменился, его надо передать сокету. */
    public fun onBitrate(bitrateKbps: Int, nowNanos: Long): Boolean {
        if (bitrateKbps >= plainKbps) {
            pendingKbps = 0
            plainKbps = bitrateKbps
            return change()
        }
        if (plainKbps > USUAL_KBPS && bitrateKbps < plainKbps / 2) crashUntilNanos = nowNanos + CRASH_NANOS
        if (pendingKbps == 0) pendingSinceNanos = nowNanos
        pendingKbps = bitrateKbps
        return false
    }

    /**
     * Свежая статистика сокета. true — темп сменился, его надо передать сокету.
     *
     * @param inputKbps сколько кодеры отдают на самом деле, см. [InputRate]; 0 — не известно.
     */
    public fun onStats(sndBufferMs: Int, rttMs: Int, nowNanos: Long, inputKbps: Int = 0): Boolean {
        rttNorm.onRtt(rttMs, nowNanos)
        // неподтверждённое лежит в буфере не меньше RTT, даже когда всё хорошо
        val drained = sndBufferMs in 0..max(DRAINED_MS, rttMs * 3 / 2)
        val networkFree = rttMs - rttNorm.ms <= min(rttNorm.ms, JAM_MS) + FREE_MS
        val crashed = nowNanos < crashUntilNanos
        if (pendingKbps != 0 && (drained || crashed || nowNanos - pendingSinceNanos >= MAX_WAIT_NANOS)) {
            plainKbps = pendingKbps
            pendingKbps = 0
        }
        if (!networkFree) {
            // в забитую сеть быстрее не зальёшь, только очередь станет длиннее: отпускаем её, а потом берём чуть меньше
            if (boostedKbps > plainKbps) limitKbps = (boostedKbps * LIMIT_SHARE).toInt()
            boostedKbps = 0
        } else if (drained) {
            boostedKbps = 0
            limitKbps = 0
        } else if (!crashed && sndBufferMs > rttMs + BACKLOG_MS && nowNanos - boostedAtNanos >= BOOST_EVERY_NANOS) {
            boostedAtNanos = nowNanos
            // меньше этого отдавать бесполезно: буфер так и будет полон, а его содержимое — опаздывать
            val needKbps = inputKbps * INPUT_SHARE - AUDIO_KBPS
            val now = max(boostedKbps, plainKbps)
            val next = when {
                limitKbps == 0 -> max(now * BOOST_STEP, needKbps)
                now < limitKbps -> limitKbps.toDouble()
                else -> now * NEAR_STEP
            }
            boostedKbps = min(next, max(plainKbps * BOOST_MAX, needKbps * DRAIN_MAX)).toInt()
        }
        return change()
    }

    public fun reset() {
        kbps = 0
        plainKbps = 0
        pendingKbps = 0
        boostedKbps = 0
        limitKbps = 0
        crashUntilNanos = 0L
        rttNorm.reset()
    }

    private fun change(): Boolean {
        val next = max(plainKbps, boostedKbps)
        if (next == kbps) return false
        kbps = next
        return true
    }

    private companion object {
        const val DRAINED_MS = 200

        /**
         * Чуть полный буфер темпом не лечим: он бывает от повторов. Прежний приёмник belabox просит повторить и то, что
         * просто пришло не по порядку, и ускорение делало таких повторов в полтора раза больше.
         */
        const val BACKLOG_MS = 500
        const val MAX_WAIT_NANOS = 5_000_000_000L
        const val CRASH_NANOS = 1_000_000_000L
        const val FREE_MS = 40

        /**
         * Такая очередь — затор, сколько бы ни было обычно: в долгом заторе обычный RTT и сам растёт вслед за очередью.
         */
        const val JAM_MS = 300
        const val BOOST_STEP = 1.3
        const val NEAR_STEP = 1.05
        const val LIMIT_SHARE = 0.7
        const val BOOST_MAX = 4.0

        /** Буфер опорожняем вдвое быстрее, чем он наполняется: полный уходит за полторы секунды. */
        const val DRAIN_MAX = 2.0

        /** Настоящий поток плюс 15 %: остальной запас приложение и libsrt добавят сами. */
        const val INPUT_SHARE = 0.8
        const val AUDIO_KBPS = 128
        const val BOOST_EVERY_NANOS = 180_000_000L
    }
}
