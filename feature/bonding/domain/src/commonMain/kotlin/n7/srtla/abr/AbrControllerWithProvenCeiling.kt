package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Не поднимает битрейт выше того, что сеть уже проносила. В темноте кодер даёт 300 кбит/с, сколько ни задай:
 * очереди нет, и автобитрейт дорастал до 4500. Камеру открыли — поток прыгнул, и сеть захлебнулась.
 *
 * Запас — как в Moblin: 1,7 от ушедшего, но не меньше, чем ушедшее плюс [MARGIN_KBPS].
 */
internal class AbrControllerWithProvenCeiling(
    private val delegate: AbrController,
    private var config: AbrConfig,
) : AbrController {
    private val history = ArrayDeque<AbrSample>()

    /** Наибольший поток без перегрузки. Забывается за полминуты вдвое: на ходу сеть меняется, дома — нет. */
    private var provenKbps = 0.0
    private var ceilingKbps = config.maxKbps
    private var lastKbps = config.maxKbps

    init {
        reset(config.maxKbps)
    }

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        if (decision.reason == "skip") return decision
        val down = decision.reason.startsWith("down")
        prove(sample, down)
        val capped = moveCeiling()
        // потолок сдвинулся вниз — прежний битрейт уже не годится, подождать замера нельзя
        val kbps = if (capped) min(decision.targetKbps, ceilingKbps) else decision.targetKbps
        val changed = kbps != lastKbps
        lastKbps = kbps
        return AbrDecision(kbps, changed, if (kbps < decision.targetKbps) "proven" else decision.reason)
    }

    override fun reset(startKbps: Int) {
        history.clear()
        // стартовому битрейту верим: с чего-то начинать надо
        provenKbps = startKbps.toDouble() + config.extraKbps
        lastKbps = startKbps
        ceilingKbps = config.maxKbps
        delegate.updateConfig(config)
        delegate.reset(startKbps)
        moveCeiling()
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        ceilingKbps = min(ceilingKbps, config.maxKbps)
        delegate.updateConfig(config.copy(maxKbps = ceilingKbps))
        moveCeiling()
    }

    private fun prove(sample: AbrSample, down: Boolean) {
        val previous = history.lastOrNull()
        if (previous != null && sample.deliveredBytesTotal < previous.deliveredBytesTotal) history.clear()
        history.addLast(sample)
        while (history.size > 2 && sample.nowNanos - history[1].nowNanos >= WINDOW_NANOS) history.removeFirst()
        val first = history.first()
        val nanos = sample.nowNanos - first.nowNanos
        if (nanos < MIN_WINDOW_NANOS) return
        val flow = max(0L, sample.deliveredBytesTotal - first.deliveredBytesTotal) * 8_000_000.0 / nanos
        val faded = provenKbps * 0.5.pow((sample.nowNanos - (previous ?: sample).nowNanos) / HALF_LIFE_NANOS)
        // под перегрузкой прежним заслугам не верим: сеть уже другая
        provenKbps = if (down) min(faded, flow) else max(faded, flow)
    }

    private fun moveCeiling(): Boolean {
        val room = max(provenKbps * HEADROOM, provenKbps + MARGIN_KBPS) - config.extraKbps
        val next = room.roundToInt().coerceIn(config.minKbps, config.maxKbps)
        // вниз — заметными ступенями: кодеру и журналу незачем новое число пять раз в секунду
        if (next == ceilingKbps || next < ceilingKbps && next > ceilingKbps * STEP_DOWN) return false
        ceilingKbps = next
        delegate.updateConfig(config.copy(maxKbps = next))
        return true
    }

    private companion object {
        const val HEADROOM = 1.7
        const val MARGIN_KBPS = 1_000
        const val STEP_DOWN = 0.9
        const val WINDOW_NANOS = 2_000_000_000L
        const val MIN_WINDOW_NANOS = 600_000_000L
        const val HALF_LIFE_NANOS = 30_000_000_000.0
    }
}
