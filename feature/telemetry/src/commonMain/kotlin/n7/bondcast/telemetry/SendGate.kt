package n7.bondcast.telemetry

import n7.bondcast.stream.StreamSecond
import kotlin.math.max
import kotlin.math.min

/**
 * Сколько байт можно отправить прямо во время эфира, не помешав ему.
 *
 * Отправляем только при явном запасе: автобитрейт давно не снижал, очередь не растёт, буфер почти
 * пуст. И даже тогда — не больше [PORTION_MS] эфира за раз: порция встаёт в ту же очередь сети, и
 * накопленное за плохое место, отправленное разом, само заставило бы автобитрейт снизить картинку.
 * Время считаем секундами эфира: часы телефона могут прыгнуть.
 */
internal class SendGate {
    private val rtts = ArrayDeque<Int>()
    private var secondsSinceCut = 0
    private var goodSeconds = 0
    private var bitrateKbps = 0
    private var fresh = false

    /** Соединение новое: сначала разгон, данным там не место. */
    fun onConnected() {
        rtts.clear()
        secondsSinceCut = 0
        goodSeconds = 0
        fresh = false
    }

    fun onBitrate(fromKbps: Int, toKbps: Int) {
        if (toKbps < fromKbps) secondsSinceCut = 0
    }

    fun onSecond(second: StreamSecond, latencyMs: Int) {
        val stats = second.stats
        if (stats == null || second.bitrateKbps <= 0) {
            onConnected()
            return
        }
        fresh = true
        secondsSinceCut++
        bitrateKbps = second.bitrateKbps
        rtts.addLast(stats.rttMs)
        if (rtts.size > NORM_SECONDS) rtts.removeFirst()
        // раньше секунды libsrt пакеты не выбрасывает, какой бы малой ни была задержка
        val buffer = max(latencyMs, 1_000)
        val queue = max(stats.rttMs - rtts.min(), second.linkQueueMs)
        val good = queue < MAX_QUEUE_MS && stats.sndBufferMs <= buffer / 4 && second.sndBufferMaxMs <= buffer / 2
        goodSeconds = if (good) goodSeconds + 1 else 0
    }

    /** 0 — сейчас нельзя. Второй раз подряд без новой секунды — тоже 0: о сети ничего не известно. */
    fun budget(): Int {
        val known = fresh
        fresh = false
        val quiet = known && secondsSinceCut >= QUIET_SECONDS && goodSeconds >= GOOD_SECONDS
        // кбит/с × мс = биты
        return if (quiet) (min(MAX_BYTES, bitrateKbps * PORTION_MS / 8) - OVERHEAD_BYTES).coerceAtLeast(0) else 0
    }

    private companion object {
        /** Сеть тянет битрейт, значит, порция добавит очереди не больше этого — меньше [MAX_QUEUE_MS]. */
        const val PORTION_MS = 50
        const val MAX_BYTES = 32 * 1024

        /** Заголовки запроса и служебные пакеты. */
        const val OVERHEAD_BYTES = 1024
        const val QUIET_SECONDS = 10
        const val GOOD_SECONDS = 3
        const val NORM_SECONDS = 30

        /** С такого же роста задержки перегрузкой её считает автобитрейт. */
        const val MAX_QUEUE_MS = 60
    }
}
