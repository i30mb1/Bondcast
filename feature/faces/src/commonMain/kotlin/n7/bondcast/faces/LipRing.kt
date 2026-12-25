package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.sin

/**
 * Внутренний край губ раскрытого рта, сглаженный, и треугольники горла по нему.
 *
 * @param soft ширина мягкого края в пикселях
 */
internal class LipRing(val soft: Double) {

    /** Точки края, x и y: по часовой стрелке от левого уголка, верхняя губа — первые [UPPER]. */
    val points = Floats(COUNT * 2)

    /** Насколько тёмное горло у каждой. */
    val deep = Floats(COUNT)

    /** @param moved [JawWarp.moved]. @param open 0..1. */
    fun build(moved: Floats, open: Double) {
        val ids = FaceMesh.INNER
        val n = ids.size
        for (i in 0 until n) {
            val a = ids[(i + n - 1) % n] * 2
            val b = ids[i] * 2
            val c = ids[(i + 1) % n] * 2
            val d = ids[(i + 2) % n] * 2
            for (k in 0 until SMOOTH) {
                val u = k / SMOOTH.toDouble()
                val o = i * SMOOTH + k
                points[o * 2] = curve(moved[a], moved[b], moved[c], moved[d], u)
                points[o * 2 + 1] = curve(moved[a + 1], moved[b + 1], moved[c + 1], moved[d + 1], u)
                // верхняя губа — точки 0..10
                deep[o] = if (i + u <= 10) open * sin(PI * (i + u) / 10) else 0.0
            }
        }
    }

    /**
     * Горло с мягким краем, по три вершины на треугольник; всего [THROAT].
     *
     * @param cx @param cy середина рта. @param depth насколько темно там. @param vertex x, y, раскрытие, темнота
     */
    inline fun throat(cx: Double, cy: Double, open: Double, depth: Double, vertex: (Double, Double, Double, Double) -> Unit) {
        for (i in 0 until COUNT) {
            val j = (i + 1) % COUNT
            val before = (i + COUNT - 1) % COUNT
            val after = (i + 2) % COUNT
            val ax = points[i * 2]
            val ay = points[i * 2 + 1]
            val bx = points[j * 2]
            val by = points[j * 2 + 1]
            vertex(cx, cy, open, depth)
            vertex(ax, ay, open, deep[i])
            vertex(bx, by, open, deep[j])
            // мягкий край наружу, по нормалям на обоих концах
            var tx = bx - points[before * 2]
            var ty = by - points[before * 2 + 1]
            var tl = length(tx, ty).orOne()
            val ux = ax + ty / tl * soft
            val uy = ay - tx / tl * soft
            tx = points[after * 2] - ax
            ty = points[after * 2 + 1] - ay
            tl = length(tx, ty).orOne()
            val vx = bx + ty / tl * soft
            val vy = by - tx / tl * soft
            vertex(ax, ay, open, deep[i])
            vertex(bx, by, open, deep[j])
            vertex(ux, uy, 0.0, 0.0)
            vertex(ux, uy, 0.0, 0.0)
            vertex(bx, by, open, deep[j])
            vertex(vx, vy, 0.0, 0.0)
        }
    }

    companion object {
        /** Отрезков между соседними точками губ. */
        private const val SMOOTH = 3
        val COUNT = FaceMesh.INNER.size * SMOOTH
        const val UPPER = 10 * SMOOTH

        /** Вершин в [throat]. */
        val THROAT = COUNT * 9
    }
}
