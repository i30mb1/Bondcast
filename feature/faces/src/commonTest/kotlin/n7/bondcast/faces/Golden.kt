package n7.bondcast.faces

import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сверка с эталоном, который пишет golden-tools.mjs: кадр, потом строки «имя число число…». */
internal class Golden(text: String) {

    private val frames = text.split("frame ").drop(1).associate { frame ->
        val lines = frame.trim().lines()
        lines[0].toInt() to lines.drop(1).associate { line ->
            line.substringBefore(' ') to line.split(' ').drop(1).filter { it.isNotEmpty() }.map { it.toDouble() }
        }
    }
    private var worst = 0.0

    /** @param numbers те же числа из общего кода, по имени. */
    fun compare(frame: Int, numbers: (String) -> List<Double>) {
        for ((name, expected) in frames[frame].orEmpty()) {
            val actual = numbers(name)
            assertEquals(expected.size, actual.size, "кадр $frame, $name")
            for (k in expected.indices) {
                val difference = abs(expected[k] - actual[k]) / (1 + abs(expected[k]))
                worst = maxOf(worst, difference)
                assertTrue(difference < TOLERANCE, "кадр $frame, $name, число $k: было ${expected[k]}, стало ${actual[k]}")
            }
        }
    }

    fun finish() {
        assertTrue(frames.isNotEmpty())
        println("наибольшее расхождение с JS: $worst")
    }

    companion object {
        private const val TOLERANCE = 1e-5

        /** Средние по столбцам и одна строка целиком. */
        fun digest(stream: VertexStream): List<Double> {
            val n = stream.count
            if (n == 0) return listOf(0.0)
            val stride = stream.stride
            val mean = DoubleArray(stride)
            for (i in 0 until n * stride) mean[i % stride] += stream.data[i] / n
            val row = (n * .37).toInt()
            return listOf(n.toDouble()) + mean.toList() + List(stride) { stream.data[row * stride + it] }
        }
    }
}

internal fun FloatArray.numbers(): List<Double> = map { it.toDouble() }
