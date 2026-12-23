package n7.srtla.abr

/** Снижения пишет все, а подъём идёт мелкими шагами дважды в секунду — его не чаще раза в [RAISE_LOG_NANOS]. */
internal class AbrControllerWithLogging(
    private val delegate: AbrController,
    private val log: (String) -> Unit,
) : AbrController {

    private var lastLogNanos = 0L

    /** Битрейт до этого шага: без него десяток мелких шагов подъёма читается в журнале как один прыжок. */
    private var lastKbps = 0
    private var lastLoss = 0
    private var lastSparing = Sparing.None

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        val from = lastKbps
        if (decision.changed) lastKbps = decision.targetKbps
        val due = decision.reason.startsWith("down") || sample.nowNanos - lastLogNanos >= RAISE_LOG_NANOS
        if (decision.changed && due) {
            lastLogNanos = sample.nowNanos
            log(
                "ABR ${decision.reason} $from → ${decision.targetKbps} kbps " +
                    "(rtt=${sample.rttMs}ms sndBuf=${sample.sndBufferMs}ms " +
                    "loss=+${sample.pktLossTotal - lastLoss}/${sample.pktLossTotal} drop=${sample.pktDropTotal})",
            )
            lastLoss = sample.pktLossTotal
        }
        if (decision.sparing != lastSparing) {
            lastSparing = decision.sparing
            log("бережём звук: ${describe(decision.sparing)} (rtt=${sample.rttMs}ms sndBuf=${sample.sndBufferMs}ms)")
        }
        return decision
    }

    override fun reset(startKbps: Int) {
        log("ABR reset → $startKbps kbps")
        lastLogNanos = 0L
        lastKbps = startKbps
        lastLoss = 0
        lastSparing = Sparing.None
        delegate.reset(startKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        log("ABR limits ${config.minKbps}–${config.maxKbps} kbps, latency ${config.latencyMs}ms")
        delegate.updateConfig(config)
    }

    private fun describe(sparing: Sparing): String = listOfNotNull(
        "картинка замерла".takeIf { sparing.stillPicture },
        "звук тонкий".takeIf { sparing.thinAudio },
    ).joinToString().ifEmpty { "больше не нужно" }

    private companion object {
        const val RAISE_LOG_NANOS = 5_000_000_000L
    }
}
