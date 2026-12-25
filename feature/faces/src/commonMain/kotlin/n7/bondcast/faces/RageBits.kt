package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.max

/** Искры из пасти и копоть, которая сыплется с лица. */
internal class RageBits {

    private val bits = Floats(CAPACITY * STRIDE)
    private var count = 0

    fun clear() {
        count = 0
    }

    /** @param radius @param life @param dark насколько чернит. @param heat ноль — копоть, иначе искра. @param weight тяжесть, высот лица в с². */
    fun add(x: Double, y: Double, vx: Double, vy: Double, radius: Double, life: Double, dark: Double, heat: Double, weight: Double) {
        if (count >= CAPACITY) return
        val o = count++ * STRIDE
        bits[o + X] = x
        bits[o + Y] = y
        bits[o + VX] = vx
        bits[o + VY] = vy
        bits[o + RADIUS] = radius
        bits[o + AGE] = 0.0
        bits[o + LIFE] = life
        bits[o + HEAT] = heat
        bits[o + DARK] = dark
        bits[o + WEIGHT] = weight
    }

    fun move(size: Double, t: Double, dt: Double, air: RageAir) {
        var kept = 0
        for (i in 0 until count) {
            val o = i * STRIDE
            bits[o + AGE] += dt
            if (bits[o + AGE] >= bits[o + LIFE]) continue
            val isHot = bits[o + HEAT] > 0
            val drag = exp(-dt * (if (isHot) 2.6 else 1.4))
            air.at(bits[o + X] / size, bits[o + Y] / size, 0.0, t)
            bits[o + VX] = bits[o + VX] * drag + air.x * size * 2.4 * dt
            bits[o + VY] = bits[o + VY] * drag + (bits[o + WEIGHT] * (if (isHot) -.4 else 1.0) + air.y * 2.4) * size * dt
            bits[o + X] += bits[o + VX] * dt
            bits[o + Y] += bits[o + VY] * dt
            if (kept != i) bits.raw.copyInto(bits.raw, kept * STRIDE, o, o + STRIDE)
            kept++
        }
        count = kept
    }

    /** Дописывает в [into]: место и след; радиус, свет, темнота, жар. @param shown сколько лица видно. */
    fun fill(into: VertexStream, t: Double, shown: Double) {
        val d = into.data
        val rest = 1 - smooth(RageTimeline.LENGTH_S - .2, RageTimeline.LENGTH_S - .04, t)
        for (i in 0 until count) {
            if (into.isFull) return
            val o = i * STRIDE
            val q = into.next()
            val age = bits[o + AGE] / bits[o + LIFE]
            val isHot = bits[o + HEAT] > 0
            val streak = if (isHot) .030 else .012
            d[q] = bits[o + X]
            d[q + 1] = bits[o + Y]
            d[q + 2] = bits[o + VX] * streak
            d[q + 3] = bits[o + VY] * streak
            d[q + 4] = max(bits[o + RADIUS], .9)
            d[q + 5] = if (isHot) 1.6 * (1 - age) * shown else 0.0
            d[q + 6] = bits[o + DARK] * (1 - age * age) * rest * shown
            d[q + 7] = bits[o + HEAT] * (1 - age)
        }
    }

    companion object {
        /** На лицо. */
        const val CAPACITY = 200

        private const val X = 0
        private const val Y = 1
        private const val VX = 2
        private const val VY = 3
        private const val RADIUS = 4
        private const val AGE = 5
        private const val LIFE = 6
        private const val HEAT = 7
        private const val DARK = 8
        private const val WEIGHT = 9
        private const val STRIDE = 10
    }
}
