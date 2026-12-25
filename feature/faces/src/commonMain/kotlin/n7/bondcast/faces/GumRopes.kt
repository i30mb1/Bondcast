package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Нитки, которые свисают с прилипшей жвачки: тянутся, качаются за головой, потом уходят обратно. */
internal class GumRopes {

    val stream = VertexStream(COUNT * (STEPS + 1) * 2, 4, 3, 2)

    /** @param show [GumScene.show]. */
    fun fill(f: GumFace, t: Double, show: Int) {
        stream.count = 0
        for (from in PLACES.indices step STRIDE) fill(f, t, show, from)
    }

    private fun fill(f: GumFace, t: Double, show: Int, from: Int) {
        val point = PLACES[from + if (f.side > 0) 0 else 1].toInt()
        val at = PLACES[from + 3]
        val grown = (.25 + .75 * smooth(at, at + 1.1, t)) * smooth(at, at + .12, t) * (1 - smooth(4.20, 4.44, t))
        val long = PLACES[from + 2] * (.65 + .7 * hash(show, 60 + from)) * f.size * grown
        // к краю лица нитка тоньше: сбоку ей не с чего свисать
        val thick = PLACES[from + 4] * f.size * (1 - smooth(4.34, 4.46, t)) * smooth(.004, .040, long / f.size) *
            smooth(.30, .55, f.normals.data[point * 3 + 2])
        if (long < 2 || thick < .3) return skip()

        val besideX = PLACES[from + 5] * f.side
        val besideY = PLACES[from + 6]
        val x = f.points[point * 2] + besideX * f.size
        val y = f.points[point * 2 + 1] + besideY * f.size
        val own = .9 + .5 * hash(from, 3)
        val swing = (f.lag[0] * 1.5 * own + .012 * sin(t * 7.3 * own + from)) * f.size * min(long / f.size / .14, 1.4)
        val down = long - abs(swing) * .18 + f.lag[1] * .5 * f.size
        for (j in 0..STEPS) {
            val u = j / STEPS.toDouble()
            val slope = 2 * swing * u
            val l = length(slope, down).orOne()
            val r = thick * radius(u, from)
            for (edge in 0..1) {
                val o = stream.next()
                stream.data[o] = x + swing * u * u
                stream.data[o + 1] = y + down * u
                stream.data[o + 2] = down / l
                stream.data[o + 3] = -slope / l
                stream.data[o + 4] = edge * 2.0 - 1
                stream.data[o + 5] = r
                stream.data[o + 6] = u
                stream.data[o + 7] = GumMesh.canon[point * 2] + besideX
                stream.data[o + 8] = GumMesh.canon[point * 2 + 1] + besideY
            }
        }
    }

    /** Широкая у лица, капля на конце. */
    private fun radius(u: Double, from: Int): Double {
        val end = smooth(.93, 1.0, u)
        return ((1 - smooth(.02, .22, u)) + .48 + .16 * sin(u * 11 + from) * smooth(.1, .3, u) + 1.25 * smooth(.72, .93, u)) *
            sqrt(1 - end * end) * sqrt(smooth(-.01, .07, u))
    }

    /** Нитки пока нет: место в сетке занимает точка. */
    private fun skip() {
        repeat((STEPS + 1) * 2) {
            val o = stream.next()
            stream.data.raw.fill(0f, o, o + stream.stride)
        }
    }

    companion object {
        const val STEPS = 28
        private const val STRIDE = 7

        /** Точка сетки, она же у зеркального лица, длина, когда появится, радиус, сдвиг от точки. */
        private val PLACES = doubleArrayOf(
            201.0, 421.0, .165, 2.72, .0060, 0.0, .004,
            430.0, 210.0, .085, 2.90, .0044, .010, .020,
            32.0, 262.0, .110, 2.82, .0050, -.018, .010,
            199.0, 199.0, .130, 2.95, .0052, .020, .012,
            212.0, 432.0, .100, 2.78, .0046, 0.0, .010,
            434.0, 214.0, .075, 3.05, .0042, 0.0, .004,
        )
        val COUNT = PLACES.size / STRIDE
    }
}
