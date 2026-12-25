package n7.bondcast.stream

import n7.srtla.abr.AbrConfig
import kotlin.math.min

/**
 * С чего начинать после обрыва. Обычные 1500 кбит/с слабую сеть сразу забивают, и голос первые секунды стоит в очереди. Поэтому, если эфир
 * оборвался на этих же сетях и они не везли и [WEAK_KBPS], начинаем с них.
 *
 * Судим только по секундам с очередью: там сеть занята целиком, а без очереди доходит ровно столько, сколько дали. Секунды, когда не
 * дошло ничего, не в счёт: из лифта сеть может вернуться и хорошей. А крохи — в счёт: 25.12.2026 по 3G доходило 7 кбит/с, такие секунды
 * мы пропускали и трижды начинали с 1500, хотя сеть не везла и ста. Появилась или ушла сеть — прежнее не о ней. Смену 3G на LTE без новых разрешений не узнать, и
 * хорошая сеть после слабой дойдёт до двух мегабит на секунду позже.
 */
internal class WeakStart {
    private class Second(val nanos: Long, val kbps: Double)

    private val busy = ArrayDeque<Second>()
    private var links = emptySet<Int>()
    private var lastNanos = 0L

    /** Начало текущей секунды; 0 — соединение новое. */
    private var fromNanos = 0L
    private var fromBytes = 0L

    fun onSample(nowNanos: Long, confirmedBytes: Long, queueMs: Int, links: Set<Int>) {
        if (links != this.links) {
            this.links = links
            busy.clear()
            fromNanos = 0L
        }
        lastNanos = nowNanos
        if (fromNanos == 0L || confirmedBytes < fromBytes) {
            fromNanos = nowNanos
            fromBytes = confirmedBytes
            return
        }
        val nanos = nowNanos - fromNanos
        if (nanos < SECOND) return
        val kbps = (confirmedBytes - fromBytes) * 8_000_000.0 / nanos
        fromNanos = nowNanos
        fromBytes = confirmedBytes
        if (queueMs >= BUSY_QUEUE_MS && kbps > 0) busy.addLast(Second(nowNanos, kbps))
        while (busy.isNotEmpty() && nowNanos - busy.first().nanos > WINDOW_NANOS) busy.removeFirst()
    }

    /** Новое соединение: с какого битрейта начать. */
    fun startKbps(nowNanos: Long, links: Set<Int>, config: AbrConfig): Int {
        fromNanos = 0L
        val same = links.isNotEmpty() && links == this.links && nowNanos - lastNanos < FORGET_NANOS
        val weak = same && busy.size >= MIN_SECONDS && busy.sumOf { it.kbps } / busy.size < WEAK_KBPS
        return if (weak) min(WEAK_KBPS.coerceIn(config.minKbps, config.maxKbps), config.startKbps) else config.startKbps
    }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val WEAK_KBPS = 800
        const val BUSY_QUEUE_MS = 150
        const val MIN_SECONDS = 2

        /** Мёртвое соединение замечаем за 10–16 с, и всё это время судить не по чему. */
        const val WINDOW_NANOS = 45 * SECOND

        /** Дольше — человек уже в другом месте. */
        const val FORGET_NANOS = 120 * SECOND
    }
}
