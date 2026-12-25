package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.sqrt

/** Поворот, размер и сдвиг, которыми запомненное лицо ложится на нынешнее (способ Хорна). Считаем по точкам, которым мимика не мешает. */
internal class MidasFit {

    private val from = DoubleArray(3)
    private val to = DoubleArray(3)
    private var scale = 1.0
    private val turn = DoubleArray(9)

    private val spread = DoubleArray(9)
    private val matrix = DoubleArray(16)
    private var q = DoubleArray(4)
    private var next = DoubleArray(4)

    fun measure(a: Floats, b: Floats) {
        from.fill(0.0)
        to.fill(0.0)
        for (i in STABLE) for (k in 0..2) {
            from[k] += a[i * 3 + k] / STABLE.size
            to[k] += b[i * 3 + k] / STABLE.size
        }
        spread.fill(0.0)
        var sizeA = 0.0
        var sizeB = 0.0
        for (i in STABLE) for (p in 0..2) {
            val u = a[i * 3 + p] - from[p]
            val w = b[i * 3 + p] - to[p]
            sizeA += u * u
            sizeB += w * w
            for (k in 0..2) spread[p * 3 + k] += u * (b[i * 3 + k] - to[k])
        }
        scale = sqrt(sizeB / max(sizeA, 1e-6))
        fillMatrix()
        findTurn(sqrt(sizeA * sizeB))
    }

    private fun fillMatrix() {
        val s = spread
        set(0, s[0] + s[4] + s[8], s[5] - s[7], s[6] - s[2], s[1] - s[3])
        set(1, s[5] - s[7], s[0] - s[4] - s[8], s[1] + s[3], s[6] + s[2])
        set(2, s[6] - s[2], s[1] + s[3], s[4] - s[0] - s[8], s[5] + s[7])
        set(3, s[1] - s[3], s[6] + s[2], s[5] + s[7], s[8] - s[0] - s[4])
    }

    private fun set(row: Int, a: Double, b: Double, c: Double, d: Double) {
        matrix[row * 4] = a
        matrix[row * 4 + 1] = b
        matrix[row * 4 + 2] = c
        matrix[row * 4 + 3] = d
    }

    /** Поворот — главный собственный вектор: множим, пока не встанет. */
    private fun findTurn(shift: Double) {
        q[0] = 1.0
        for (i in 1..3) q[i] = .01
        repeat(ROUNDS) {
            var sum = 0.0
            for (i in 0..3) {
                var v = shift * q[i]
                for (k in 0..3) v += matrix[i * 4 + k] * q[k]
                next[i] = v
                sum += v * v
            }
            val l = sqrt(sum).orOne()
            for (i in 0..3) next[i] /= l
            q = next.also { next = q }
        }
        val (w, x, y, z) = q
        turn[0] = 1 - 2 * (y * y + z * z)
        turn[1] = 2 * (x * y - w * z)
        turn[2] = 2 * (x * z + w * y)
        turn[3] = 2 * (x * y + w * z)
        turn[4] = 1 - 2 * (x * x + z * z)
        turn[5] = 2 * (y * z - w * x)
        turn[6] = 2 * (x * z - w * y)
        turn[7] = 2 * (y * z + w * x)
        turn[8] = 1 - 2 * (x * x + y * y)
    }

    /** Потом сдвинуть всё. */
    fun push(x: Double, y: Double) {
        to[0] += x
        to[1] += y
    }

    /** Где по оси [axis] теперь точка [i]. */
    fun place(points: Floats, i: Int, axis: Int): Double {
        val x = points[i * 3] - from[0]
        val y = points[i * 3 + 1] - from[1]
        val z = points[i * 3 + 2] - from[2]
        return to[axis] + scale * (turn[axis * 3] * x + turn[axis * 3 + 1] * y + turn[axis * 3 + 2] * z)
    }

    private companion object {
        val STABLE = intArrayOf(10, 151, 9, 8, 168, 6, 197, 195, 5, 4, 33, 133, 263, 362, 127, 356, 234, 454, 109, 338, 54, 284, 93, 323)
        const val ROUNDS = 40
    }
}
