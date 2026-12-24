package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Бесшовный шум [SIDE]×[SIDE], четыре независимых слоя по три октавы. Считается полосами: вся картинка разом — это пропущенный кадр эфира.
 */
internal class NoiseTile {

    private val data = Floats(SIDE * SIDE * LAYERS)

    /** Узлы решётки каждой октавы: считать их на каждую точку — в сотни раз больше работы. */
    private val lattice = Array(LAYERS * OCTAVES) { i ->
        val layer = i / OCTAVES
        val cells = CELLS shl (i % OCTAVES)
        DoubleArray(cells * cells) { hash(it % cells + layer * 101 + cells * 7, it / cells + layer * 57) }
    }
    private val lowest = DoubleArray(LAYERS) { 9.0 }
    private val highest = DoubleArray(LAYERS) { -9.0 }
    private var row = 0

    /** Следующие [rows] строк; true — готово. */
    fun fill(rows: Int): Boolean {
        val until = min(SIDE, row + rows)
        for (y in row until until) for (x in 0 until SIDE) for (layer in 0 until LAYERS) {
            var sum = 0.0
            var amp = 1.0
            for (octave in 0 until OCTAVES) {
                sum += amp * at(lattice[layer * OCTAVES + octave], CELLS shl octave, x, y)
                amp *= .45
            }
            data[(y * SIDE + x) * LAYERS + layer] = sum
            lowest[layer] = min(lowest[layer], sum)
            highest[layer] = max(highest[layer], sum)
        }
        row = until
        if (row < SIDE) return false
        for (i in 0 until data.size) {
            val layer = i % LAYERS
            data[i] = (data[i] - lowest[layer]) / (highest[layer] - lowest[layer])
        }
        return true
    }

    private fun at(nodes: DoubleArray, cells: Int, x: Int, y: Int): Double {
        val u = x.toDouble() / SIDE * cells
        val v = y.toDouble() / SIDE * cells
        val i = floor(u).toInt()
        val j = floor(v).toInt()
        val a = ease(u - i)
        val b = ease(v - j)
        val right = (i + 1) % cells
        val below = (j + 1) % cells * cells
        return mix(
            mix(nodes[j * cells + i], nodes[j * cells + right], a),
            mix(nodes[below + i], nodes[below + right], a), b,
        )
    }

    private fun ease(t: Double) = t * t * t * (t * (t * 6 - 15) + 10)

    /** Все уменьшенные копии, начиная с полной. Сами, а не видеочипом: уменьшать половинную точность умеет не каждый. */
    fun levels(): List<FloatArray> {
        val levels = arrayListOf(data.raw)
        var side = SIDE
        while (side > 1) {
            val from = levels.last()
            val line = side * LAYERS
            side /= 2
            levels += FloatArray(side * side * LAYERS) { i ->
                val o = i / LAYERS / side * 2 * line + i / LAYERS % side * 2 * LAYERS + i % LAYERS
                (from[o] + from[o + LAYERS] + from[o + line] + from[o + line + LAYERS]) / 4
            }
        }
        return levels
    }

    companion object {
        const val SIDE = 256
        private const val LAYERS = 4
        private const val OCTAVES = 3

        /** Клеток в первой октаве, в каждой следующей вдвое больше. */
        private const val CELLS = 8
    }
}
