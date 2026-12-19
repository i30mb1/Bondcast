package n7.srtla.abr

/** Снижения пишет все, а подъём идёт мелкими шагами дважды в секунду — его не чаще раза в [RAISE_LOG_NANOS]. */
internal class AbrControllerWithLogging(
    private val delegate: AbrController,
    private val log: (String) -> Unit,
) : AbrController {

    private var lastLogNanos = 0L

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        val due = decision.reason.startsWith("down") || sample.nowNanos - lastLogNanos >= RAISE_LOG_NANOS
        if (decision.changed && due) {
            lastLogNanos = sample.nowNanos
            log(
                "ABR ${decision.reason} → ${decision.targetKbps} kbps " +
                    "(rtt=${sample.rttMs}ms sndBuf=${sample.sndBufferMs}ms loss=${sample.pktLossTotal} drop=${sample.pktDropTotal})",
            )
        }
        return decision
    }

    override fun reset(startKbps: Int) {
        log("ABR reset → $startKbps kbps")
        lastLogNanos = 0L
        delegate.reset(startKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        log("ABR limits ${config.minKbps}–${config.maxKbps} kbps, latency ${config.latencyMs}ms")
        delegate.updateConfig(config)
    }

    private companion object {
        const val RAISE_LOG_NANOS = 5_000_000_000L
    }
}
