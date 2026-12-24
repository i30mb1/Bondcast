package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.pow

/** Что за кадр добавилось к плёнке на подбородке. Сама плёнка живёт в видеопамяти, у каждого лица своя плитка. */
internal class VomitFilm(private val isStriped: Boolean) {

    /** x, y и радиусы на плитке; номер плитки, толщина, цвет. */
    val dabs = VertexStream(900, 4, 4)

    private val at = Floats(2)

    fun build(faces: Array<VomitFace>, t: Double) {
        dabs.count = 0
        for (f in faces) {
            if (!f.isUsed || f.shown == 0.0) continue
            if (t > VomitTimeline.READY && t < VomitTimeline.DRY) soak(f, t)
            if (f.isChinReady) for (i in 0 until Runner.COUNT) runner(f, i * Runner.STRIDE, t)
        }
    }

    /** @param l @param k место на подбородке, см. [VomitFace.path]. @param r радиус в высотах лица. */
    private fun dab(f: VomitFace, l: Double, k: Double, r: Double, thickness: Double, color: Double) {
        if (dabs.isFull) return
        f.path(l, k, f.canon, at)
        val d = dabs.data
        val o = dabs.next()
        d[o] = at[0] / WIDTH + .5
        d[o + 1] = (at[1] - TOP) / HEIGHT
        d[o + 2] = r / WIDTH
        d[o + 3] = r / HEIGHT
        d[o + 4] = f.slot.toDouble()
        d[o + 5] = thickness
        d[o + 6] = color
    }

    /** Пока течёт, подбородок мокнет от губы вниз. */
    private fun soak(f: VomitFace, t: Double) {
        val spread = smooth(.36, 1.0, t)
        val strength = smooth(VomitTimeline.READY - .02, .5, t)
        for (i in 0 until 15) {
            val l = (i / 14.0 * 2 - 1) * .80
            val deep = .12 + (.12 + .80 * noise(i * 1.1, f.slot * 11 + 3).pow(1.6)) * spread * (1 - .45 * l * l)
            val color = if (isStriped) .5 + .47 * l else .10 + .28 * noise(l * 3, f.slot + 2)
            for (j in 0 until 5) {
                val down = j / 4.0
                val n = noise(i * 1.7 + 4, j * 1.3 + f.slot * 5)
                val thickness = (.52 + .34 * n) * (1 - .55 * l * l * l * l) * strength * (1 - .42 * down)
                dab(f, l + .06 * (n - .5), .02 + (deep - .02) * down, .036 - .010 * down, thickness, color)
            }
        }
    }

    private fun runner(f: VomitFace, o: Int, t: Double) {
        val r = f.runners
        if (t <= r[o + Runner.WAIT] || r[o + Runner.IS_GONE] != 0.0) return
        val k = r[o + Runner.K]
        val color = r[o + Runner.COLOR]
        val seed = r[o + Runner.SEED]
        val wide = .45 + .85 * noise(k * 7, seed)
        if (t > r[o + Runner.LAST]) { // тяжёлая капля с коротким хвостом
            val radius = max(r[o + Runner.R], .0085)
            dab(f, VomitChin.runnerPlace(r, o, k), k, radius * (1.15 + .3 * wide), 2.4, color)
            for (j in 1 until 5) {
                val b = k - j * .035
                if (b > .04) dab(f, VomitChin.runnerPlace(r, o, b), b, radius * (1 - .15 * j), 2.2 - .28 * j, color)
            }
            return
        }
        dab(f, VomitChin.runnerPlace(r, o, k), k, r[o + Runner.R] * 1.1 * wide * smooth(0.0, .12, k), 1.25, color)
        r[o + Runner.FARTHEST] = max(r[o + Runner.FARTHEST], k)
        repeat(4) { // след подпитываем в разных местах, и он не рвётся
            r[o + Runner.FILL] = (r[o + Runner.FILL] + .381966) % 1.0
            val b = mix(.04, r[o + Runner.FARTHEST], r[o + Runner.FILL])
            dab(f, VomitChin.runnerPlace(r, o, b), b, r[o + Runner.R] * (.42 + .75 * noise(b * 7, seed)), 1.05, color)
        }
    }

    companion object {
        /** Сторона плитки в точках. */
        const val TILE = 192

        // место плитки на лице, в высотах лица от середины рта
        const val WIDTH = .72
        const val TOP = -.16
        const val HEIGHT = .56 - TOP
    }
}
