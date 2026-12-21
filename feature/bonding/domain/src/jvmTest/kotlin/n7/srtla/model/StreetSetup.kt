package n7.srtla.model

import n7.srtla.abr.AbrConfig
import n7.srtla.scheduler.WindowParams

/** Настройки как в приложении: автоматический минимум и звук 128 кбит/с. */
internal object StreetSetup {
    val config = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000, floorKbps = 150, extraKbps = 200)

    fun run(
        specs: List<LinkSpec>,
        seed: Int,
        seconds: Int,
        dark: (Double) -> Boolean = { false },
        encoder: PhoneEncoder? = null,
        measuredInput: Boolean = true,
        trace: ((String) -> Unit)? = null,
        onDecision: ((seconds: Double, targetKbps: Int, queueMs: Int) -> Unit)? = null,
    ) = BondModel(
        specs, WindowParams(), seed, seconds, Camera(seed, seconds, encoder, dark), config,
        measuredInput = measuredInput, trace = trace, onDecision = onDecision,
    ).run()
}
