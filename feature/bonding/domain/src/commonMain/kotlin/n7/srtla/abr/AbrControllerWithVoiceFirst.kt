package n7.srtla.abr

import kotlin.math.max
import kotlin.math.min

/** Автобитрейт, который на очень слабой сети бережёт голос, см. [VoiceFirst]. */
internal class AbrControllerWithVoiceFirst(
    private val delegate: AbrController,
    private var config: AbrConfig,
) : AbrController {
    private val voice = VoiceFirst()
    private var applied = config
    private var thinAudio = false
    private var sparing = Sparing.None

    /** Битрейт, на котором картинка замерла. */
    private var heldKbps = config.maxKbps

    override fun onSample(sample: AbrSample): AbrDecision {
        val decision = delegate.onSample(sample)
        val next = voice.onSample(sample, decision.targetKbps, goodKbps = min(GOOD_KBPS, config.maxKbps))
        if (next.stillPicture && !sparing.stillPicture) heldKbps = decision.targetKbps
        sparing = next
        // просьбу о тонком звуке кодер мог и не выполнить — считаем по тому, что идёт на самом деле
        thinAudio = sample.thinAudio
        apply()
        return decision.copy(sparing = next)
    }

    override fun reset(startKbps: Int) {
        voice.reset()
        sparing = Sparing.None
        thinAudio = false
        apply()
        delegate.reset(startKbps)
    }

    override fun updateConfig(config: AbrConfig) {
        this.config = config
        heldKbps = min(heldKbps, config.maxKbps)
        apply()
    }

    private fun apply() {
        val extra = if (thinAudio) config.thinExtraKbps else config.extraKbps
        val next = if (sparing.stillPicture) {
            // видео почти не идёт: поднимать битрейт не по чему судить
            val top = max(heldKbps, config.floorKbps)
            config.copy(maxKbps = top, minKbps = min(config.minKbps, top), extraKbps = extra)
        } else {
            config.copy(extraKbps = extra)
        }
        if (next == applied) return
        applied = next
        delegate.updateConfig(next)
    }

    private companion object {
        /**
         * 24.12.2026 сеть долго держалась у тысячи, битрейт то и дело нырял чуть ниже, и сжатый звук шёл почти половину прогулки.
         * Ещё ниже нельзя: уже на 900 полный звук чаще возвращается и тут же уходит (сеть 2500 с провалами до 200).
         */
        const val GOOD_KBPS = 950
    }
}
