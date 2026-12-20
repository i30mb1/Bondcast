package n7.srtla.model

import n7.srtla.abr.encoderAskKbps
import kotlin.math.max
import kotlin.random.Random

/**
 * Кодеры, измеренные 20.12.2026 на телефоне владельца (Nothing A024, 1080p24 HEVC) на видео с прогулки и на «улице на ходу».
 */
internal fun interface PhoneEncoder {
    fun kbps(second: Double, targetKbps: Int, gain: Double): Double

    companion object {
        /**
         * VBR: хуже сорокового квантователя не жмёт. На домашней сцене ниже 640 кбит/с не опускается, на ходу по улице — ниже
         * 2700, хоть 150 ему задай.
         */
        fun stubborn(seed: Int, seconds: Int, from: Int = 1_000, to: Int = 3_000): PhoneEncoder {
            val random = Random(seed * 6_151 + 7)
            var floor = random.nextDouble(from.toDouble(), to.toDouble())
            val floors = DoubleArray(seconds + 1) {
                // сцена меняется не каждую секунду: шли по улице, остановились у стены
                if (random.nextDouble() < SCENE_CHANGE) floor = random.nextDouble(from.toDouble(), to.toDouble())
                floor
            }
            return PhoneEncoder { second, target, gain -> max(target * gain, floors[minOf(second.toInt(), seconds)]) }
        }

        /** CBR: слушается за доли секунды, но сцену на ходу ниже [LEAST_KBPS] не сжимает и он — хуже квантователя нет. */
        val obedient = PhoneEncoder { _, target, gain ->
            // разброс у него 0,93–1,05 от заданного, вчетверо меньше, чем у VBR
            max(encoderAskKbps(target) * (1 + (gain - 1.2) * 0.2), LEAST_KBPS)
        }

        private const val SCENE_CHANGE = 0.08
        private const val LEAST_KBPS = 350.0
    }
}
