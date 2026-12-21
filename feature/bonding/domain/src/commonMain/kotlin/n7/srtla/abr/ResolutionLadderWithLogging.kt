package n7.srtla.abr

/** Пишет каждую смену ступени: их за эфир единицы. */
internal class ResolutionLadderWithLogging(
    private val delegate: ResolutionLadder,
    private val log: (String) -> Unit,
) : ResolutionLadder {
    override val height: Int get() = delegate.height

    override fun onSample(nowNanos: Long, targetKbps: Int, queueMs: Int): Int {
        val from = delegate.height
        val to = delegate.onSample(nowNanos, targetKbps, queueMs)
        if (to != from) log("кадр ${if (to < from) "вниз" else "наверх"} ${from}p → ${to}p (битрейт $targetKbps, очередь $queueMs мс)")
        return to
    }

    override fun reset() {
        val from = delegate.height
        delegate.reset()
        if (delegate.height != from) log("кадр с начала: ${from}p → ${delegate.height}p")
    }
}
