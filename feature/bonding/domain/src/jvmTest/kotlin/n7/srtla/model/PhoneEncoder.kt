package n7.srtla.model

import n7.srtla.abr.encoderAskKbps
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Кодеры, измеренные 20.12.2026 на телефоне владельца (Nothing A024, 1080p24 HEVC) на видео с прогулки и на «улице на ходу».
 */
internal fun interface PhoneEncoder {
    fun kbps(second: Double, targetKbps: Int, gain: Double, extra: Double): Double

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
            return PhoneEncoder { second, target, gain, _ -> max(target * gain, floors[minOf(second.toInt(), seconds)]) }
        }

        /** CBR: слушается за доли секунды, но сцену на ходу ниже [LEAST_KBPS] не сжимает и он — хуже квантователя нет. */
        val obedient = PhoneEncoder { _, target, gain, extra ->
            // разброс у него 0,93–1,05 от заданного, вчетверо меньше, чем у VBR
            max(encoderAskKbps(target, extra) * (1 + (gain - 1.2) * 0.2), LEAST_KBPS)
        }

        /**
         * CBR на A024, HEVC 1080p24: на сложной сцене выходит 84–97 % прошенного. Простой больше [easy] и не нужно, а сцена меняется
         * сразу: шли мимо стены, вышли на улицу.
         */
        fun mixed(seed: Int, seconds: Int, easy: IntRange = 1_000..3_000): PhoneEncoder {
            val random = Random(seed * 7_877 + 3)
            val most = DoubleArray(seconds + 1)
            var at = 0
            var simple = true
            while (at <= seconds) {
                val value = if (simple) random.nextInt(easy.first, easy.last + 1).toDouble() else Double.MAX_VALUE
                repeat(8 + random.nextInt(14)) { if (at <= seconds) most[at++] = value }
                simple = !simple
            }
            return PhoneEncoder { second, target, gain, extra -> (encoderAskKbps(target, extra) * measured(gain)).coerceIn(LEAST_KBPS, max(LEAST_KBPS, most[minOf(second.toInt(), seconds)])) }
        }

        /** То же без простых сцен. */
        val complex = PhoneEncoder { _, target, gain, extra -> max(encoderAskKbps(target, extra) * measured(gain), LEAST_KBPS) }

        /** Сложная сцена, а с [from] по [to] секунду простая: 1500 кбит/с, сколько ни задай. */
        fun easyBetween(from: Double, to: Double) = PhoneEncoder { second, target, gain, extra ->
            if (second in from..to) min(1_500.0, encoderAskKbps(target, extra).toDouble()) else complex.kbps(second, target, gain, extra)
        }

        /** iPhone: просим ровно столько, сколько решил автобитрейт, без запаса на качество. */
        val exact = PhoneEncoder { _, target, gain, _ -> max(target * measured(gain), LEAST_KBPS) }

        private fun measured(gain: Double) = 0.84 + (gain - 0.9) / 0.6 * 0.13

        private const val SCENE_CHANGE = 0.08
        private const val LEAST_KBPS = 350.0
    }
}
