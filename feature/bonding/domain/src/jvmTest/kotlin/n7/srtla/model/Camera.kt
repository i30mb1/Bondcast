package n7.srtla.model

import kotlin.math.min
import kotlin.random.Random

/**
 * Кодер телефона, как он вёл себя на прогулке 19.12.2026: в движении даёт в 0,9–1,5 раза больше заданного
 * (при 800 в сеть уходило 1300, при 4500 — до 7000), а в темноте — сотню килобит, сколько ни задай.
 */
internal class Camera(
    seed: Int,
    seconds: Int,
    /** Как кодер слушается; null — просто перебирает, как выше. */
    private val encoder: PhoneEncoder? = null,
    private val dark: (Double) -> Boolean = { false },
) {
    private val gain = DoubleArray(seconds + 1)

    init {
        val random = Random(seed * 7919 + 13)
        var value = 1.2
        for (i in gain.indices) {
            value = (value + (1.2 - value) * 0.1 + (random.nextDouble() - 0.5) * 0.3).coerceIn(0.9, 1.5)
            gain[i] = value
        }
    }

    fun videoKbps(second: Double, targetKbps: Int, extra: Double = 0.0): Double {
        if (dark(second)) return min(DARK_KBPS, targetKbps.toDouble())
        val gain = gain[min(second.toInt(), gain.size - 1)]
        return encoder?.kbps(second, targetKbps, gain, extra) ?: (targetKbps * gain)
    }

    private companion object {
        const val DARK_KBPS = 100.0
    }
}
