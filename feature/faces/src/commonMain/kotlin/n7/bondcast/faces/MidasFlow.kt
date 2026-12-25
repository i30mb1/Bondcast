package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Карта потока по плитке [MidasMesh]: когда золото дойдёт до точки, расстояние до рваного края, когда растает и где брови.
 *
 * Поток — кратчайший путь по неровному склону: вниз быстро, вбок медленно, а брови, нос и губы он обходит и смыкается за ними.
 * Считается один раз, частями: на телефоне это десятки миллисекунд.
 */
internal class MidasFlow {

    /** По четыре числа на точку, y вниз. */
    val data = Floats(SIDE * SIDE * 4)

    /** Куда бьёт струя, в высотах лица от середины плитки. */
    val pourX = mix(x(FaceMesh.FOREHEAD), x(BROW), .45)
    val pourY = mix(y(FaceMesh.FOREHEAD), y(BROW), .45)

    private val speed = Floats(SIDE * SIDE)
    private var arrival = Floats(SIDE * SIDE)
    private val heap = MidasHeap()

    private val oval = line(FaceMesh.OVAL + FaceMesh.OVAL[0])
    private val ridges = RIDGES.map(::line)
    private val brows = BROWS.map(::line)

    /** Каждый `yield` — следующий кадр камеры. */
    suspend fun SequenceScope<Unit>.prepare() {
        for (row in 0 until SIDE) {
            for (i in 0 until SIDE) measure(i, row)
            if (row % ROWS == ROWS - 1) yield(Unit)
        }
        arrival.raw.fill(FAR)
        start()
        while (heap.size > 0) {
            spread()
            yield(Unit)
        }
        close()
        soften()
        for (i in 0 until SIDE * SIDE) data[i * 4] = arrival[i]
    }

    private fun x(point: Int) = (MidasMesh.places[point * 2] - .5) * MidasMesh.TILE

    private fun y(point: Int) = (MidasMesh.places[point * 2 + 1] - .5) * MidasMesh.TILE

    /** Ломаная через точки лица: x, y подряд. */
    private fun line(points: IntArray) = DoubleArray(points.size * 2) { if (it % 2 == 0) x(points[it / 2]) else y(points[it / 2]) }

    private fun at(cell: Int) = ((cell + .5) / SIDE - .5) * MidasMesh.TILE

    private fun cell(at: Double) = floor((at / MidasMesh.TILE + .5) * SIDE).toInt().coerceIn(0, SIDE - 1)

    // ---------- склон, край и таяние

    private fun measure(i: Int, j: Int) {
        val x = at(i)
        val y = at(j)
        val o = j * SIDE + i
        var slow = 1.0
        for (k in ridges.indices) slow *= 1 - RIDGE_SLOW[k] * exp(-square(distance(x, y, ridges[k]) / RIDGE_WIDTH[k]))
        speed[o] = slow * (.34 + 1.45 * noise(x * 8.5 + 30, y * 1.6 + 9)) * (.75 + .5 * noise(x * 17, y * 6 + 50))
        data[o * 4 + 1] = edge(x, y)
        data[o * 4 + 2] = melting(x, y)
        data[o * 4 + 3] = smooth(.050, .025, brows.minOf { distance(x, y, it) }) * smooth(.40, .31, abs(x))
    }

    /** До овала лица, и край рваный: у волос и под подбородком золота больше. */
    private fun edge(x: Double, y: Double): Double {
        val inside = if (isInside(x, y)) 1 else -1
        val top = smooth(.1, -.4, y)
        val low = smooth(.36, .50, y)
        val rag = (noise(x * 11 + 3, y * 5 + 7) - .5) * mix(.10, .17, top) * (1 - low * .7) + (noise(x * 26, y * 12 + 3) - .5) * .05 * (1 - low * .6)
        val more = mix(mix(.015, .13, top * smooth(.40, .02, abs(x))), .125, low * smooth(.34, .16, abs(x)))
        return inside * distance(x, y, oval) + more + rag * (1 - .6 * smooth(.1, .3, y))
    }

    private fun isInside(x: Double, y: Double): Boolean {
        var isInside = false
        for (n in 0 until oval.size - 2 step 2) {
            val fromY = oval[n + 1]
            val toY = oval[n + 3]
            if ((fromY > y) != (toY > y) && x < (oval[n + 2] - oval[n]) * (y - fromY) / (toY - fromY) + oval[n]) isInside = !isInside
        }
        return isInside
    }

    /** Сверху вниз языками; у носа, в глазницах и на кончике носа держится дольше. */
    private fun melting(x: Double, y: Double): Double {
        val socket = exp(-square((abs(x) - .17) / .07) - square((y + .13) / .05)) + wing(x, y, 129) + wing(x, y, 358) +
            .8 * exp(-(square(x - x(FaceMesh.LIP_BOTTOM)) / .006 + square(y - y(FaceMesh.LIP_BOTTOM) - .05) / .0008))
        val tip = exp(-(square(x - x(FaceMesh.NOSE)) / .0016 + square(y - y(FaceMesh.NOSE) - .01) / .0022))
        val tongue = noise(x * 13 + 70, y * 1.1 + 2)
        return 3.50 + .74 * clamp((y + .58) / 1.1, 0.0, 1.1) + (tongue - .5) * .42 + .14 * min(socket, 1.0) + .10 * tip -
            .34 * smooth(.34, .58, abs(x)) + (noise(x * 24, y * 4) - .5) * .05
    }

    private fun wing(x: Double, y: Double, point: Int) = exp(-(square(x - x(point)) + square(y - y(point))) / .0022)

    private fun square(x: Double) = x * x

    private fun distance(x: Double, y: Double, line: DoubleArray): Double {
        var nearest = 81.0
        for (n in 0 until line.size - 2 step 2) {
            val ex = line[n + 2] - line[n]
            val ey = line[n + 3] - line[n + 1]
            val k = clamp(((x - line[n]) * ex + (y - line[n + 1]) * ey) / (ex * ex + ey * ey + 1e-9), 0.0, 1.0)
            nearest = min(nearest, square(x - line[n] - ex * k) + square(y - line[n + 1] - ey * k))
        }
        return sqrt(nearest)
    }

    // ---------- путь золота

    /** Откуда течёт: из-под струи, а потом от волос. */
    private fun start() {
        for (i in 0 until SIDE) {
            val x = at(i)
            val y = hairline(x)
            if (y > 0) continue
            reach(cell(y - .18) * SIDE + i, .34 + .55 * noise(x * 6.5 + 11, 3) + .7 * max(0.0, abs(x) - .12))
        }
        reach(cell(pourY) * SIDE + cell(pourX), (MidasTimeline.HIT - .015).toFloat().toDouble())
    }

    /** Верхний край овала над этим столбцом. */
    private fun hairline(x: Double): Double {
        var y = 9.0
        for (n in 0 until oval.size - 2 step 2) {
            val from = oval[n]
            val to = oval[n + 2]
            if ((from > x) != (to > x)) y = min(y, oval[n + 1] + (oval[n + 3] - oval[n + 1]) * (x - from) / (to - from))
        }
        return y
    }

    private fun reach(cell: Int, time: Double) {
        if (time >= arrival[cell]) return
        arrival[cell] = time
        heap.add(time, cell)
    }

    /** Несколько сотен клеток по очереди. */
    private fun spread() {
        repeat(CELLS) {
            if (heap.size == 0) return
            val time = heap.firstTime
            val from = heap.firstCell
            heap.removeFirst()
            // в клетке время округлено до Float, и часть их сюда не проходит — в образце так же, и рисунок потока от этого
            if (time > arrival[from]) return@repeat
            val i = from % SIDE
            val j = from / SIDE
            for (s in STEP_X.indices) {
                val x = i + STEP_X[s]
                val y = j + STEP_Y[s]
                if (x < 0 || y < 0 || x >= SIDE || y >= SIDE) continue
                val to = y * SIDE + x
                val next = time + STEP_COST[s] * 2 / (speed[from] + speed[to])
                if (next < arrival[to] - 1e-5) reach(to, next)
            }
        }
    }

    /** К застыванию закрыто всё; а первая клякса — круглая. */
    private fun close() {
        for (j in 0 until SIDE) for (i in 0 until SIDE) {
            val o = j * SIDE + i
            val time = arrival[o].let { if (it < .9) it else .9 + .40 * (1 - exp(-(it - .9) / .40)) }
            // сначала в память Float, как в образце
            arrival[o] = time
            val l = length(at(i) - pourX, (at(j) - pourY) * .85) * (1 + .5 * (noise(i * .16 + 5, j * .16) - .5))
            arrival[o] = mix(MidasTimeline.HIT - .02 + l * 1.15, arrival[o], smooth(.04, .17, l))
        }
    }

    /** Сгладить складки сетки. */
    private fun soften() {
        var next = Floats(SIDE * SIDE)
        repeat(4) {
            for (j in 0 until SIDE) for (i in 0 until SIDE) {
                var sum = 0.0
                var weight = 0
                for (b in -1..1) for (a in -1..1) {
                    val x = i + a
                    val y = j + b
                    if (x < 0 || y < 0 || x >= SIDE || y >= SIDE) continue
                    val k = (2 - abs(a)) * (2 - abs(b))
                    sum += arrival[y * SIDE + x] * k
                    weight += k
                }
                next[j * SIDE + i] = sum / weight
            }
            arrival = next.also { next = arrival }
        }
    }

    companion object {
        /** Сторона карты. */
        const val SIDE = 96

        private const val ROWS = 12
        private const val CELLS = 2500
        private const val FAR = 9f
        private const val BROW = 151

        /** Препятствия: брови, переносица, крылья носа, губы. */
        private val RIDGES = listOf(
            intArrayOf(46, 53, 52, 65, 55), intArrayOf(276, 283, 282, 295, 285), intArrayOf(168, 6, 197, 195, 5, 4, 1),
            intArrayOf(48, 64, 98), intArrayOf(278, 294, 327), intArrayOf(61, 40, 37, 0, 267, 270, 291), intArrayOf(146, 181, 17, 405, 375),
        )
        private val RIDGE_SLOW = doubleArrayOf(.72, .72, .80, .6, .6, .55, .5)
        private val RIDGE_WIDTH = doubleArrayOf(.034, .034, .036, .025, .025, .022, .022)

        /** Верхний и нижний край каждой брови. */
        private val BROWS = listOf(
            intArrayOf(70, 63, 105, 66, 107), intArrayOf(46, 53, 52, 65, 55), intArrayOf(300, 293, 334, 296, 336), intArrayOf(276, 283, 282, 295, 285),
        )

        /** Шаги во все стороны до четырёх клеток, без повторов направления: иначе фронт выходит гранёным. */
        private val STEPS = (-4..4).flatMap { x -> (-4..4).map { y -> x to y } }.filter { (x, y) -> greatestDivisor(abs(x), abs(y)) == 1 }
        private val STEP_X = IntArray(STEPS.size) { STEPS[it].first }
        private val STEP_Y = IntArray(STEPS.size) { STEPS[it].second }

        /** Сколько идти в эту сторону: вниз быстро, вбок и особенно вверх — медленно. */
        private val STEP_COST = DoubleArray(STEPS.size) {
            val l = length(STEP_X[it].toDouble(), STEP_Y[it].toDouble())
            val down = STEP_Y[it] / l
            l * MidasMesh.TILE / SIDE * length(down / (if (down > 0) 1.36 else .42), STEP_X[it] / l / .70)
        }

        private fun greatestDivisor(a: Int, b: Int): Int = if (b == 0) a else greatestDivisor(b, a % b)
    }
}
