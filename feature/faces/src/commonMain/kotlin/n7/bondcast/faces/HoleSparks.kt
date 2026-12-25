package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Искры: кружат у диска, влетают в рот вслед за дырой, вылетают с отрыжкой. */
internal class HoleSparks {

    /** Для видеочипа: место и полуось; радиус, яркость, жар. */
    val stream = VertexStream(CAPACITY, 4, 4)

    private val sparks = Floats(CAPACITY * Spark.STRIDE)
    private var count = 0
    private var rest = 0.0
    private var blown = 0
    private var seed = 1

    /** @param t когда начинаем: то, что уже должно было вылететь, разом не вылетит. */
    fun restart(t: Double) {
        count = 0
        rest = 0.0
        blown = embers(t).toInt()
        seed = 1
        stream.count = 0
    }

    /** @param x @param y середина рта. */
    fun step(hole: HolePath, x: Double, y: Double, size: Double, t: Double, dt: Double) {
        blow(x, y, size, t)
        orbit(hole, size, t, dt)
        val isSwallowed = HoleTimeline.swallow(t) > .02
        for (i in 0 until count) {
            val o = i * Spark.STRIDE
            var ax = 0.0
            var ay = 0.0
            if (sparks[o + Spark.IS_EMBER] == 0.0) {
                val dx = (if (isSwallowed) x else hole.x) - sparks[o + Spark.X]
                val dy = (if (isSwallowed) y else hole.y) - sparks[o + Spark.Y]
                val d = sqrt(dx * dx + dy * dy) + 1
                val pull = if (isSwallowed) size * 26 else hole.mass * hole.mass * 2600 / d * 5 / hole.mass
                ax = dx / d * pull
                ay = dy / d * pull
                if (d < (if (isSwallowed) size * .035 else hole.mass * 5)) sparks[o + Spark.AGE] = GONE
                if (isSwallowed) slow(o, exp(-dt * 5))
            } else {
                ay = size * 1.1
                slow(o, exp(-dt * 4.2))
            }
            sparks[o + Spark.VX] += ax * dt
            sparks[o + Spark.VY] += ay * dt
            sparks[o + Spark.X] += sparks[o + Spark.VX] * dt
            sparks[o + Spark.Y] += sparks[o + Spark.VY] * dt
            sparks[o + Spark.AGE] += dt
        }
        dropOld()
    }

    private fun slow(o: Int, k: Double) {
        sparks[o + Spark.VX] *= k
        sparks[o + Spark.VY] *= k
    }

    /** За десятую долю секунды изо рта. */
    private fun blow(x: Double, y: Double, size: Double, t: Double) {
        val want = embers(t)
        while (blown < want) {
            blown++
            val a = random() * 6.283
            val d = .35 + .65 * random()
            val speed = size * (2.2 + 8 * random() * random())
            val lx = cos(a) * d
            val ly = sin(a) * d * .7 + .10
            val life = .16 + .55 * random() * random()
            val radius = size * (.0018 + .0058 * random() * random())
            add(x + lx * size * .045, y + ly * size * .035, lx * speed, ly * speed - size * .1, life, radius, .25 + .75 * random(), isEmber = true)
        }
    }

    private fun embers(t: Double) = EMBERS * smooth(HoleTimeline.BURP - .01, HoleTimeline.BURP + .16, t)

    private fun orbit(hole: HolePath, size: Double, t: Double, dt: Double) {
        rest += 70 * bump(t, .9, 1.6, 3.0, 3.35) * dt
        while (rest > 1) {
            rest -= 1
            val a = random() * 6.283
            val r = hole.mass * (13 + 9 * random())
            val x = cos(a)
            val y = sin(a) * .55
            val speed = hole.mass * 34
            val life = .5 + .5 * random()
            val radius = max(1.1, size * (.0012 + .0018 * random()))
            add(hole.x + x * r, hole.y + y * r, y * speed * 1.4, -x * speed, life, radius, .2 + .7 * random(), isEmber = false)
        }
    }

    private fun add(x: Double, y: Double, vx: Double, vy: Double, life: Double, radius: Double, heat: Double, isEmber: Boolean) {
        if (count >= CAPACITY) return
        val o = count++ * Spark.STRIDE
        sparks[o + Spark.X] = x
        sparks[o + Spark.Y] = y
        sparks[o + Spark.VX] = vx
        sparks[o + Spark.VY] = vy
        sparks[o + Spark.AGE] = 0.0
        sparks[o + Spark.LIFE] = life
        sparks[o + Spark.RADIUS] = radius
        sparks[o + Spark.HEAT] = heat
        sparks[o + Spark.IS_EMBER] = if (isEmber) 1.0 else 0.0
    }

    private fun dropOld() {
        var kept = 0
        for (i in 0 until count) {
            val o = i * Spark.STRIDE
            if (sparks[o + Spark.AGE] >= sparks[o + Spark.LIFE]) continue
            if (kept != i) sparks.raw.copyInto(sparks.raw, kept * Spark.STRIDE, o, o + Spark.STRIDE)
            kept++
        }
        count = kept
    }

    /** @param shown 0..1: насколько вообще виден эффект. */
    fun build(t: Double, shown: Double) {
        stream.count = 0
        if (shown <= 0) return
        val d = stream.data
        val tick = floor(t * 24 + 1e-4).toInt()
        for (i in 0 until count) {
            val o = i * Spark.STRIDE
            val q = stream.next()
            val age = sparks[o + Spark.AGE]
            val life = sparks[o + Spark.LIFE]
            d[q] = sparks[o + Spark.X] - sparks[o + Spark.VX] * STREAK
            d[q + 1] = sparks[o + Spark.Y] - sparks[o + Spark.VY] * STREAK
            d[q + 2] = sparks[o + Spark.VX] * STREAK
            d[q + 3] = sparks[o + Spark.VY] * STREAK
            d[q + 4] = sparks[o + Spark.RADIUS]
            d[q + 5] = smooth(0.0, .08, age) * (1 - smooth(life * .5, life, age)) * (.5 + .6 * hash(i, tick)) * shown
            d[q + 6] = sparks[o + Spark.HEAT] * (1 - age / life * .6)
        }
    }

    private fun random() = hash(seed++, 31)

    private object Spark {
        const val X = 0
        const val Y = 1
        const val VX = 2
        const val VY = 3
        const val AGE = 4
        const val LIFE = 5
        const val RADIUS = 6
        const val HEAT = 7

        /** Не ноль — из отрыжки: дыра её уже не тянет. */
        const val IS_EMBER = 8
        const val STRIDE = 9
    }

    private companion object {
        const val CAPACITY = 220
        const val EMBERS = 190

        /** Старше любой. */
        const val GONE = 9.0

        /** Половина смаза за кадр ролика, секунды. */
        const val STREAK = 1.0 / 24 * .30
    }
}
