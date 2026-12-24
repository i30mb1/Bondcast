package n7.bondcast.faces

import kotlin.math.pow

/** Свободная капля. */
internal object Bead {
    const val X = 0
    const val Y = 1
    const val Z = 2
    const val VX = 3
    const val VY = 4
    const val VZ = 5
    const val R = 6
    const val COLOR = 7

    /** Не ноль — с конца порванной нитки слюны: такую рисуем целиком. */
    const val IS_LAST = 8
    const val AGE = 9
    const val SEED = 10

    /** Место лица, [VomitFace.slot]. */
    const val FACE = 11
    const val STRIDE = 12
}

/** Свободные капли всех лиц. */
internal class VomitSpray(private val isStriped: Boolean) {

    val beads = Floats(CAPACITY * Bead.STRIDE)
    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun forget(slot: Int) = keep { beads[it + Bead.FACE].toInt() != slot }

    fun add(f: VomitFace, x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double, r: Double, color: Double, isLast: Boolean = false) {
        if (count >= CAPACITY) return
        val o = count++ * Bead.STRIDE
        beads[o + Bead.X] = x
        beads[o + Bead.Y] = y
        beads[o + Bead.Z] = z
        beads[o + Bead.VX] = vx
        beads[o + Bead.VY] = vy
        beads[o + Bead.VZ] = vz
        beads[o + Bead.R] = r
        beads[o + Bead.COLOR] = color
        beads[o + Bead.IS_LAST] = if (isLast) 1.0 else 0.0
        beads[o + Bead.AGE] = 0.0
        beads[o + Bead.SEED] = f.random()
        beads[o + Bead.FACE] = f.slot.toDouble()
    }

    /** Оторвавшийся кусок рассыпается стайкой, которая летит почти вместе. @param big самая крупная капля, в высотах лица. */
    fun cluster(
        f: VomitFace, x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double,
        n: Int, big: Double, color: Double, spread: Double,
    ) {
        val size = f.size
        for (i in 0 until n) {
            val e = (f.random() - .5) * .035
            val a = (f.random() + f.random() - 1) * size * .75 * spread
            val b = (f.random() + f.random() - 1) * size * .70 * spread
            val m = .55 + .75 * f.random()
            val r = power(f.random(), size * .0025, size * big, .85)
            val c = if (isStriped) clamp(color, 0.0, 1.0) else clamp(color + .35 * (f.random() - .5), 0.0, .75)
            add(f, x + vx * e, y + vy * e, z, vx * m + a, vy * m + b, vz * m, r, c)
        }
    }

    /** @param bottom низ кадра. */
    fun step(faces: Array<VomitFace>, dt: Double, bottom: Double) = keep { o ->
        val f = faces[beads[o + Bead.FACE].toInt()]
        beads[o + Bead.AGE] += dt
        beads[o + Bead.VY] += f.size * 5.2 * dt
        val hold = mix(1.0, .5, smooth(0.0, .35, beads[o + Bead.AGE])) * dt
        beads[o + Bead.X] += beads[o + Bead.VX] * dt + f.speedX * hold
        beads[o + Bead.Y] += beads[o + Bead.VY] * dt + f.speedY * hold
        beads[o + Bead.Z] += beads[o + Bead.VZ] * dt
        beads[o + Bead.VX] *= .995
        beads[o + Bead.AGE] <= 1.2 && beads[o + Bead.Y] <= bottom + f.size * .2
    }

    private inline fun keep(isKept: (Int) -> Boolean) {
        var kept = 0
        for (i in 0 until count) {
            val o = i * Bead.STRIDE
            if (!isKept(o)) continue
            if (kept < i) beads.raw.copyInto(beads.raw, kept * Bead.STRIDE, o, o + Bead.STRIDE)
            kept++
        }
        count = kept
    }

    private companion object {
        const val CAPACITY = 620

        /** Распределение Парето: много пыли, мало крупных. */
        fun power(u: Double, lo: Double, hi: Double, a: Double): Double {
            val k = (lo / hi).pow(a)
            return lo * (1 - u * (1 - k)).pow(-1 / a)
        }
    }
}
