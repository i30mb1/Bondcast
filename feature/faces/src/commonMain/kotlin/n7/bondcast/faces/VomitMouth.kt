package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.sin

/**
 * Маски рта: горло и верхняя губа, за которой жидкость прячется. Ещё сетки лица — для бледной кожи и для плёнки.
 *
 * @param cell пикселей кадра в точке маски
 */
internal class VomitMouth(cell: Double) {

    /** x, y; верхняя губа, горло, 0, глубина горла. */
    val mouth = VertexStream(VomitScene.FACES * 800, 2, 4)

    /** x, y; 0, 0, бледность, 0. */
    val tone = VertexStream(FaceMesh.POINTS, 2, 4)

    /** x, y; место на плёнке, её доля. */
    val skin = VertexStream(FaceMesh.POINTS, 2, 3)

    private val soft = 1.5 * cell

    /** Сглаженный край губ и глубина горла вдоль него. */
    private val ring = Floats(RING * 2)
    private val deep = Floats(RING)

    private val toneShare = Floats(FaceMesh.POINTS)
    private val skinShare = Floats(FaceMesh.POINTS)

    init {
        toneShare.raw.fill(1f)
        skinShare.raw.fill(1f)
        for (i in FaceMesh.NEAR_CORNERS) skinShare[i] = .4
        for (i in FaceMesh.INNER) skinShare[i] = .22
        for (i in FaceMesh.CORNERS) skinShare[i] = 0.0
        for (i in FaceMesh.OVAL) {
            skinShare[i] = 0.0
            toneShare[i] = 0.0
        }
    }

    fun build(faces: Array<VomitFace>, t: Double) {
        mouth.count = 0
        val jaw = VomitTimeline.jaw(t)
        for (f in faces) {
            if (!f.isUsed) continue
            val open = clamp(jaw * f.shown * 2.2, 0.0, 1.0)
            if (open < .02) continue
            contour(f, open)
            throat(f, open)
            lip(f)
        }
    }

    private fun vertex(x: Double, y: Double, lip: Double, hole: Double, depth: Double) {
        if (mouth.isFull) return
        val d = mouth.data
        val o = mouth.next()
        d[o] = x
        d[o + 1] = y
        d[o + 2] = lip
        d[o + 3] = hole
        d[o + 4] = 0.0
        d[o + 5] = depth
    }

    private fun contour(f: VomitFace, open: Double) {
        val ids = FaceMesh.INNER
        val n = ids.size
        val p = f.moved
        for (i in 0 until n) {
            val a = ids[(i + n - 1) % n] * 2
            val b = ids[i] * 2
            val c = ids[(i + 1) % n] * 2
            val d = ids[(i + 2) % n] * 2
            for (k in 0 until SMOOTH) {
                val u = k / SMOOTH.toDouble()
                val o = i * SMOOTH + k
                ring[o * 2] = curve(p[a], p[b], p[c], p[d], u)
                ring[o * 2 + 1] = curve(p[a + 1], p[b + 1], p[c + 1], p[d + 1], u)
                // верхняя губа — точки 0..10
                deep[o] = if (i + u <= 10) open * sin(PI * (i + u) / 10) else 0.0
            }
        }
    }

    private fun throat(f: VomitFace, open: Double) {
        val cx = f.x - f.axisY * f.size * .02
        val cy = f.y + f.axisX * f.size * .02
        for (i in 0 until RING) {
            val j = (i + 1) % RING
            val before = (i + RING - 1) % RING
            val after = (i + 2) % RING
            val ax = ring[i * 2]
            val ay = ring[i * 2 + 1]
            val bx = ring[j * 2]
            val by = ring[j * 2 + 1]
            vertex(cx, cy, 0.0, open, open * .34)
            vertex(ax, ay, 0.0, open, deep[i])
            vertex(bx, by, 0.0, open, deep[j])
            // мягкий край наружу, по нормалям на обоих концах
            var tx = bx - ring[before * 2]
            var ty = by - ring[before * 2 + 1]
            var tl = length(tx, ty).orOne()
            val ux = ax + ty / tl * soft
            val uy = ay - tx / tl * soft
            tx = ring[after * 2] - ax
            ty = ring[after * 2 + 1] - ay
            tl = length(tx, ty).orOne()
            val vx = bx + ty / tl * soft
            val vy = by - tx / tl * soft
            vertex(ax, ay, 0.0, open, deep[i])
            vertex(bx, by, 0.0, open, deep[j])
            vertex(ux, uy, 0.0, 0.0, 0.0)
            vertex(ux, uy, 0.0, 0.0, 0.0)
            vertex(bx, by, 0.0, open, deep[j])
            vertex(vx, vy, 0.0, 0.0, 0.0)
        }
    }

    /** Полоса над верхней губой прячет жидкость за собой. */
    private fun lip(f: VomitFace) {
        val upX = f.axisY * f.size * .22
        val upY = -f.axisX * f.size * .22
        for (i in 0 until 10 * SMOOTH) {
            val ax = ring[i * 2]
            val ay = ring[i * 2 + 1]
            val bx = ring[i * 2 + 2]
            val by = ring[i * 2 + 3]
            vertex(ax, ay, 1.0, 0.0, 0.0)
            vertex(bx, by, 1.0, 0.0, 0.0)
            vertex(ax + upX, ay + upY, 1.0, 0.0, 0.0)
            vertex(ax + upX, ay + upY, 1.0, 0.0, 0.0)
            vertex(bx, by, 1.0, 0.0, 0.0)
            vertex(bx + upX, by + upY, 1.0, 0.0, 0.0)
        }
    }

    /** Сетка в [tone] — одна на все лица: наполнить, нарисовать, наполнить следующей. */
    fun fillTone(f: VomitFace, t: Double) {
        val pale = VomitTimeline.queasy(t) * f.shown
        val d = tone.data
        tone.count = FaceMesh.POINTS
        for (i in 0 until FaceMesh.POINTS) {
            val o = i * tone.stride
            d[o] = f.moved[i * 2]
            d[o + 1] = f.moved[i * 2 + 1]
            d[o + 4] = pale * toneShare[i]
        }
    }

    /** То же для [skin]. */
    fun fillSkin(f: VomitFace) {
        val d = skin.data
        skin.count = FaceMesh.POINTS
        for (i in 0 until FaceMesh.POINTS) {
            val o = i * skin.stride
            d[o] = f.moved[i * 2]
            d[o + 1] = f.moved[i * 2 + 1]
            d[o + 2] = f.canon[i * 2] / VomitFilm.WIDTH + .5
            d[o + 3] = (f.canon[i * 2 + 1] - VomitFilm.TOP) / VomitFilm.HEIGHT
            d[o + 4] = skinShare[i]
        }
    }

    private companion object {
        /** Отрезков между соседними точками губ. */
        const val SMOOTH = 3
        val RING = FaceMesh.INNER.size * SMOOTH

        /** Кривая Катмулла — Рома. */
        fun curve(a: Double, b: Double, c: Double, d: Double, u: Double): Double =
            .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
    }
}
