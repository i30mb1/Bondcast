package n7.srtla.abr

/**
 * Ступени по [gaps] сверху вниз: первая ступень — полный кадр. За один замер — не больше одной ступени, и каждая смена начинает
 * отсчёт заново: на новой ступени надо снова продержаться, прежде чем уйти с неё. Это и есть наименьшее время на ступени.
 */
internal class ResolutionLadderImpl(
    private val gaps: List<LadderGap>,
    private val timing: LadderTiming = LadderTiming(),
) : ResolutionLadder {
    init {
        require(gaps.isNotEmpty() && gaps.zipWithNext().all { (a, b) -> a.lower == b.upper })
    }

    /** 0 — полный кадр, дальше — на сколько ступеней ниже. */
    private var step = 0
    private var downSince = NEVER
    private var rushSince = NEVER
    private var upSince = NEVER
    private var quickSince = NEVER

    /** Цель прошлого замера: снизилась — автобитрейт увидел затор, сеть не спокойна. */
    private var lastTarget = Int.MAX_VALUE

    override val height: Int get() = if (step == 0) gaps[0].upper else gaps[step - 1].lower

    override fun onSample(nowNanos: Long, targetKbps: Int, queueMs: Int): Int {
        val falling = targetKbps < lastTarget
        lastTarget = targetKbps
        val below = gaps.getOrNull(step)
        if (below != null) {
            downSince = since(downSince, targetKbps < below.downBelowKbps, nowNanos)
            rushSince = since(rushSince, targetKbps <= below.rushAtOrBelowKbps && queueMs >= timing.rushQueueMs, nowNanos)
            if (held(downSince, timing.downHoldNanos, nowNanos) || held(rushSince, timing.rushHoldNanos, nowNanos)) return move(+1)
        }
        val above = gaps.getOrNull(step - 1)
        if (above != null) {
            // спокойно — очереди в линках нет и автобитрейт не сбавлял: его сброс значит, что сеть уже не несёт (rtt, буфер)
            val calm = queueMs < timing.upQueueMs && !(falling && timing.upCalmNeedsSteadyTarget)
            upSince = since(upSince, calm && targetKbps >= above.upFromKbps, nowNanos)
            quickSince = since(quickSince, calm && targetKbps > above.upFromKbps * timing.upQuickShare, nowNanos)
            if (held(upSince, timing.upHoldNanos, nowNanos) || held(quickSince, timing.upQuickHoldNanos, nowNanos)) return move(-1)
        }
        return height
    }

    override fun reset() {
        step = 0
        lastTarget = Int.MAX_VALUE
        clear()
    }

    private fun move(by: Int): Int {
        step += by
        clear()
        return height
    }

    private fun clear() {
        downSince = NEVER
        rushSince = NEVER
        upSince = NEVER
        quickSince = NEVER
    }

    private fun since(from: Long, holds: Boolean, nowNanos: Long) = if (!holds) NEVER else if (from == NEVER) nowNanos else from

    private fun held(from: Long, hold: Long, nowNanos: Long) = from != NEVER && nowNanos - from >= hold

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}
