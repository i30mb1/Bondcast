package n7.srtla.abr

/**
 * Сколько уйдёт в сеть при заданном битрейте видео. Не столько же: есть звук и заголовки, а кодер в движении
 * перебирает. На прогулке 19.12.2026 при заданных 800 уходило 1300–1400 кбит/с, и сеть на 1100 не разгружалась.
 */
internal class WireRate(private val extraKbps: Int) {
    /** Во сколько раз кодер даёт больше заданного, когда сцена не простая. */
    private var gain = 1.0

    fun ofTarget(targetKbps: Int): Double = extraKbps + targetKbps * gain

    fun toTarget(wireKbps: Double): Double = (wireKbps - extraKbps).coerceAtLeast(0.0) / gain

    /** Звать, пока очереди нет: иначе [flowKbps] показывает сеть, а не кодер. */
    fun learn(flowKbps: Double, meanTargetKbps: Double) {
        if (meanTargetKbps <= 0.0) return
        val seen = (flowKbps - extraKbps) / meanTargetKbps
        // простая сцена легче заданного, но после неё будет и сложная: такой замер ничего не говорит
        if (seen < SIMPLE_SCENE) return
        if (seen in gain * (1 - NOISE)..gain * (1 + NOISE)) return
        gain = (gain + (seen - gain) * (if (seen > gain) LEARN_UP else LEARN_DOWN)).coerceIn(1.0, GAIN_MAX)
    }

    fun reset() {
        gain = 1.0
    }

    private companion object {
        const val SIMPLE_SCENE = 0.85
        const val NOISE = 0.05
        const val LEARN_UP = 0.1
        const val LEARN_DOWN = 0.03
        const val GAIN_MAX = 1.2
    }
}
