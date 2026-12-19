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
 */
public class SendPace {
    private var pendingKbps = 0
    private var pendingSinceNanos = 0L

    /** Темп по битрейту и во сколько раз его подняли, чтобы опустошить буфер. */
    private var plainKbps = 0
    private var boost = 1.0
    private var boostedAtNanos = 0L

    /** Обычный RTT: минимум, который медленно забывается. */
    private var rttNorm = 0.0

    public var kbps: Int = 0
        private set

    /** Новый битрейт кодера. true — темп сменился, его надо передать сокету. */
    public fun onBitrate(bitrateKbps: Int, nowNanos: Long): Boolean {
        if (bitrateKbps >= plainKbps) {
            pendingKbps = 0
            plainKbps = bitrateKbps
            return change()
        }
        if (pendingKbps == 0) pendingSinceNanos = nowNanos
        pendingKbps = bitrateKbps
        return false
    }

    /** Свежая статистика сокета. true — темп сменился, его надо передать сокету. */
    public fun onStats(sndBufferMs: Int, rttMs: Int, nowNanos: Long): Boolean {
        if (rttMs > 0) rttNorm = if (rttNorm == 0.0) rttMs.toDouble() else min(rttNorm * RTT_FADE, rttMs.toDouble())
        // неподтверждённое лежит в буфере не меньше RTT, даже когда всё хорошо
        val drained = sndBufferMs in 0..max(DRAINED_MS, rttMs * 3 / 2)
        val networkFree = rttMs <= rttNorm * 2 + FREE_MS
        if (drained || !networkFree) {
            // в забитую сеть быстрее не зальёшь, только очередь станет длиннее
            boost = 1.0
        } else if (sndBufferMs > rttMs + BACKLOG_MS && nowNanos - boostedAtNanos >= BOOST_EVERY_NANOS) {
            boostedAtNanos = nowNanos
            boost = min(boost * BOOST_STEP, BOOST_MAX)
        }
        if (pendingKbps != 0 && (drained || nowNanos - pendingSinceNanos >= MAX_WAIT_NANOS)) {
            plainKbps = pendingKbps
            pendingKbps = 0
        }
        return change()
    }

    public fun reset() {
        kbps = 0
        plainKbps = 0
        pendingKbps = 0
        boost = 1.0
        rttNorm = 0.0
    }

    private fun change(): Boolean {
        val next = (plainKbps * boost).toInt()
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
        const val FREE_MS = 40
        const val BOOST_STEP = 1.3
        const val BOOST_MAX = 4.0
        const val BOOST_EVERY_NANOS = 180_000_000L

        /** За минуту норма подрастает на 6 %: сменился путь — догонит. */
        const val RTT_FADE = 1.0002
    }
}
