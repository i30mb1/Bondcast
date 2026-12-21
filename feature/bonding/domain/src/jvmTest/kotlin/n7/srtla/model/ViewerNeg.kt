package n7.srtla.model

import kotlin.math.ln

/**
 * Что видит зритель после OBS, VMAF NEG, по тому, сколько кодер телефона выдал на самом деле. Замер 21.12.2026 на A024
 * (c2.qti.hevc, CBR, 24 к/с): 1080p — как есть, 720p и 540p — после Maxine HIGH до 1080p, всё перекодировано как OBS (NVENC CBR
 * 6000), сравнение при одних и тех же настоящих кбит/с. 1080p ниже своего дна (~220–310) не опускается — там стоит его первое
 * измеренное значение, модель туда и не заходит: её кодер на 1080p меньше [LadderEncoder] не выдаёт.
 *
 * Сцены: B — день, детальный фасад; C — бегущий асфальт с тряской, худший случай; A — тусклая комната с текстом.
 */
internal object ViewerNeg {
    private val real = intArrayOf(150, 200, 250, 300, 350, 400, 500, 600, 700, 800, 1_000, 1_200, 1_500, 2_000, 2_600)

    private val scenes = mapOf(
        "B" to mapOf(
            1_080 to doubleArrayOf(54.1, 54.1, 54.1, 62.9, 70.4, 75.3, 82.2, 86.8, 89.3, 91.3, 94.1, 95.6, 97.0, 97.9, 98.4),
            720 to doubleArrayOf(36.3, 48.5, 56.7, 61.5, 65.5, 68.5, 72.0, 74.6, 76.1, 77.3, 79.0, 80.1, 81.2, 82.3, 83.0),
            540 to doubleArrayOf(43.2, 50.5, 55.9, 58.9, 61.5, 63.6, 66.2, 68.3, 69.7, 70.8, 72.4, 73.3, 74.4, 75.3, 76.0),
        ),
        "C" to mapOf(
            1_080 to doubleArrayOf(21.2, 21.2, 21.2, 21.2, 22.9, 25.2, 29.0, 33.4, 37.7, 41.2, 46.8, 50.5, 54.5, 58.8, 62.3),
            720 to doubleArrayOf(15.2, 16.5, 19.0, 22.1, 24.7, 27.2, 31.8, 35.2, 37.4, 39.3, 42.1, 44.2, 46.6, 49.5, 51.5),
            540 to doubleArrayOf(15.6, 18.9, 21.6, 24.1, 26.2, 27.9, 30.7, 32.9, 34.5, 35.8, 38.1, 39.9, 42.1, 44.2, 46.0),
        ),
        "A" to mapOf(
            1_080 to doubleArrayOf(39.0, 48.2, 55.4, 61.2, 66.2, 70.2, 73.9, 77.0, 78.6, 80.0, 81.3, 82.3, 83.5, 84.4, 85.2),
            720 to doubleArrayOf(44.8, 55.2, 63.3, 66.1, 68.5, 70.6, 73.2, 75.3, 76.6, 77.7, 79.2, 80.1, 81.0, 81.9, 82.5),
            540 to doubleArrayOf(55.5, 61.0, 65.2, 67.5, 69.4, 70.9, 72.8, 74.2, 75.2, 75.9, 76.9, 77.5, 78.1, 78.7, 79.2),
        ),
    )

    /** Среднее по трём сценам: какая будет на прогулке, заранее не знать. */
    fun mean(height: Int, kbps: Double): Double = scenes.keys.map { of(it, height, kbps) }.average()

    fun of(scene: String, height: Int, kbps: Double): Double {
        val row = scenes.getValue(scene).getValue(height)
        val k = kbps.coerceIn(real.first().toDouble(), real.last().toDouble())
        val i = (1 until real.size).first { real[it] >= k }
        val share = (ln(k) - ln(real[i - 1].toDouble())) / (ln(real[i].toDouble()) - ln(real[i - 1].toDouble()))
        return row[i - 1] + (row[i] - row[i - 1]) * share
    }
}

/**
 * Кодер телефона с CBR, как [PhoneEncoder.obedient], но его дно зависит от размера кадра: 1080p на ходу ниже [FULL_LEAST_KBPS]
 * не сжимает, а 720p и 540p держат и 150 (замер 21.12.2026: 135–150 при заказе 150).
 */
internal class LadderEncoder(private val height: () -> Int) : PhoneEncoder {
    override fun kbps(second: Double, targetKbps: Int, gain: Double, extra: Double): Double =
        maxOf(targetKbps * (1 + extra) * (1 + (gain - 1.2) * 0.2), least(height()))

    /** Сколько выйдет в среднем: разброс кодера в обе стороны одинаковый. */
    fun mean(targetKbps: Int, height: Int): Double = maxOf(targetKbps.toDouble(), least(height))

    private fun least(height: Int) = if (height >= 1_080) FULL_LEAST_KBPS else SMALL_LEAST_KBPS

    private companion object {
        const val FULL_LEAST_KBPS = 350.0
        const val SMALL_LEAST_KBPS = 140.0
    }
}
