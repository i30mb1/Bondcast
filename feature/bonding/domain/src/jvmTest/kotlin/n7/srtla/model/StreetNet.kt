package n7.srtla.model

import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/** Случайные сети улицы: чтобы правка помогала не одному записанному маршруту. Время — с шагом 0,1 с. */
internal object StreetNet {

    fun cell(trace: IntArray) =
        LinkSpec("cell", delayMs = 20, jitterMs = 15, queueMs = 60_000, kbps = { trace[minOf(it.toInt(), trace.size - 1)].toDouble() })

    /** Сотовая на ходу: скорость блуждает, проваливается на 3–20 с и замирает на 0,3–3 с. Очередь без дна. */
    fun cell(seed: Int, seconds: Int, meanKbps: Double): LinkSpec {
        val random = Random(seed * 104_729 + meanKbps.toInt())
        val steps = seconds * 10 + 1
        val kbps = DoubleArray(steps)
        var log = 0.0
        var dipUntil = 0
        var dip = 1.0
        var frozenUntil = 0
        for (i in 0 until steps) {
            // среднее притяжение за 10 с, размах — в полтора-два раза в обе стороны
            log += -log / 100 + (random.nextDouble() - 0.5) * 0.28
            if (i > 50 && i >= dipUntil && random.nextDouble() < 1 / 400.0) {
                dipUntil = i + 30 + random.nextInt(170)
                dip = exp(ln(0.03) + random.nextDouble() * (ln(0.4) - ln(0.03)))
            }
            if (i > 50 && i >= frozenUntil && random.nextDouble() < 1 / 250.0) frozenUntil = i + 3 + random.nextInt(27)
            kbps[i] = when {
                i < frozenUntil -> 0.0
                i < dipUntil -> meanKbps * exp(log) * dip
                else -> meanKbps * exp(log)
            }
        }
        return LinkSpec(
            "cell$seed",
            delayMs = 15 + random.nextInt(40),
            jitterMs = 5 + random.nextInt(30),
            loss = if (random.nextInt(4) == 0) 0.005 else 0.0,
            queueMs = 60_000,
            kbps = { kbps[minOf((it * 10).toInt(), steps - 1)] },
        )
    }

    /** Камеру то закрывают, то открывают — у каждого третьего прогона. */
    fun dark(seed: Int, seconds: Int): (Double) -> Boolean {
        if (seed % 3 != 0) return { false }
        val random = Random(seed * 31)
        val from = 10.0 + random.nextInt(seconds / 3)
        val to = from + 15 + random.nextInt(seconds / 3)
        return { it in from..to }
    }
}
