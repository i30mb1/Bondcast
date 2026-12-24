package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.sin

/** Грязный подбородок: ручейки ложатся в плёнку на коже, нитки слюны висят на экране. */
internal class VomitChin(private val spray: VomitSpray, private val isStriped: Boolean) {

    private val at = Floats(2)

    /** @param t лицо могло появиться посреди показа: ниткам, чьё время вышло, уже не висеть. */
    fun prepare(f: VomitFace, t: Double) {
        val runners = f.runners
        for (i in 0 until Runner.COUNT) {
            val o = i * Runner.STRIDE
            val l = RUN_PLACE[i]
            val order = i * 5 % 6 // соседи не стартуют друг за другом
            runners[o + Runner.PLACE] = l + (f.random() - .5) * .12
            runners[o + Runner.K] = .05
            runners[o + Runner.WAIT] = VomitTimeline.GUSH[0] + .10 + .16 * order + f.random() * .08
            runners[o + Runner.V] = .50 + .75 * f.random()
            runners[o + Runner.R] = RUN_RADIUS[i]
            runners[o + Runner.END] = RUN_END[i]
            runners[o + Runner.SEED] = f.random() * 90
            runners[o + Runner.COLOR] = if (isStriped) .5 + .47 * l else .12 + .30 * f.random()
            runners[o + Runner.LAST] = 3.72 + .085 * order + .05 * hash(i, 77)
            runners[o + Runner.FILL] = .1
        }
        val drools = f.drools
        for (i in 0 until Drool.COUNT) {
            val o = i * Drool.STRIDE
            val l = DROOL[i * 5]
            drools[o + Drool.PLACE] = l + (f.random() - .5) * .08
            drools[o + Drool.LENGTH] = DROOL[i * 5 + 1] * (.88 + .24 * f.random())
            drools[o + Drool.AT] = DROOL[i * 5 + 2]
            drools[o + Drool.LIFE] = DROOL[i * 5 + 3]
            drools[o + Drool.R] = DROOL[i * 5 + 4]
            drools[o + Drool.COLOR] = if (isStriped) .5 + .47 * l else .14 + .28 * f.random()
            drools[o + Drool.SEED] = f.random() * 50
            if (t > DROOL[i * 5 + 2] + DROOL[i * 5 + 3]) drools[o + Drool.IS_DEAD] = 1.0
        }
        f.isChinReady = true
    }

    fun step(f: VomitFace, t: Double, dt: Double) {
        for (i in 0 until Runner.COUNT) stepRunner(f, i * Runner.STRIDE, t, dt)
        for (i in 0 until Drool.COUNT) stepDrool(f, i, t, dt)
    }

    private fun stepRunner(f: VomitFace, o: Int, t: Double, dt: Double) {
        val r = f.runners
        if (t < r[o + Runner.WAIT] || r[o + Runner.IS_GONE] != 0.0) return
        if (t > r[o + Runner.LAST]) {
            // в последний раз: тяжёлая капля съезжает к краю подбородка и падает
            if (r[o + Runner.IS_LAST] == 0.0) {
                r[o + Runner.IS_LAST] = 1.0
                if (r[o + Runner.K] > .7) r[o + Runner.K] = .25
            }
            r[o + Runner.K] += (.65 + 1.3 * smooth(0.0, .5, t - r[o + Runner.LAST])) * (.6 + .8 * noise(t * 5, r[o + Runner.SEED])) * dt
            if (r[o + Runner.K] <= 1) return
            r[o + Runner.IS_GONE] = 1.0
            f.path(runnerPlace(r, o, 1.0), 1.0, f.moved, at)
            fall(f, .0062, r[o + Runner.COLOR])
            return
        }
        val isFed = t < 3.2
        val slip = smooth(.30, .70, noise(t * 3.1, r[o + Runner.SEED])) // то стоит, то скользит
        r[o + Runner.K] += r[o + Runner.V] * (.08 + 1.05 * slip) * dt * (if (isFed) 1.0 else .4)
        if (r[o + Runner.K] <= r[o + Runner.END]) return
        r[o + Runner.K] = r[o + Runner.END]
        if (!isFed || t <= r[o + Runner.AGAIN]) return
        f.path(r[o + Runner.PLACE], r[o + Runner.END], f.moved, at)
        if (r[o + Runner.END] > .9) fall(f, .0055, r[o + Runner.COLOR])
        r[o + Runner.AGAIN] = t + .5 + f.random() * .6
        r[o + Runner.K] = .05
        r[o + Runner.END] = clamp(r[o + Runner.END] + (f.random() - .35) * .35, .5, 1.0)
    }

    private fun fall(f: VomitFace, radius: Double, color: Double) {
        spray.add(f, at[0], at[1], -f.size * .02, 0.0, f.size * .05, 0.0, f.size * (radius + .004 * f.random()), color)
    }

    private fun stepDrool(f: VomitFace, i: Int, t: Double, dt: Double) {
        val d = f.drools
        val p = f.droolPoints
        val size = f.size
        val o = i * Drool.STRIDE
        val first = i * Drool.POINTS * 4
        val e = t - d[o + Drool.AT]
        if (e < 0 || d[o + Drool.IS_DEAD] != 0.0) return
        f.path(d[o + Drool.PLACE], .10, f.moved, at)
        val lipX = at[0]
        val lipY = at[1]
        if (d[o + Drool.IS_LIVE] == 0.0) {
            d[o + Drool.IS_LIVE] = 1.0
            for (a in first until first + Drool.POINTS * 4 step 2) {
                p[a] = lipX
                p[a + 1] = lipY
            }
        }
        if (d[o + Drool.CUT] == 0.0 && e > d[o + Drool.LIFE]) {
            // рвётся у губы, конец улетает каплей
            d[o + Drool.CUT] = 2 + floor(f.random() * 3)
            d[o + Drool.CUT_AT] = t
            val a = first + (Drool.POINTS - 1) * 4
            spray.add(f, p[a], p[a + 1], -size * .02, 0.0, size * .15, 0.0, size * d[o + Drool.R] * 1.6, d[o + Drool.COLOR], isLast = true)
        }
        val cut = d[o + Drool.CUT].toInt()
        val after = if (cut != 0) t - d[o + Drool.CUT_AT] else 0.0
        if (after > .6) {
            d[o + Drool.IS_DEAD] = 1.0
            return
        }
        val wind = (noise(t * 1.3, f.slot * 5 + 1) - .5) * size * 1.6 + (noise(t * 2.1, d[o + Drool.SEED]) - .5) * size * .7
        for (j in 0 until Drool.POINTS) {
            val a = first + j * 4
            val loose = j.toDouble() / (Drool.POINTS - 1)
            val vx = (p[a] - p[a + 2]) * .915
            val vy = (p[a + 1] - p[a + 3]) * .975
            val hold = (1 - .07 * loose) * dt
            p[a + 2] = p[a] + f.speedX * hold
            p[a + 3] = p[a + 1] + f.speedY * hold
            p[a] = p[a + 2] + vx + wind * loose * dt * dt
            p[a + 1] = p[a + 3] + vy + size * 6.5 * dt * dt
        }
        // порванная нитка сжимается с обеих сторон
        val part = d[o + Drool.LENGTH] * size * smooth(-.05, d[o + Drool.LIFE] * .95, e) / (Drool.POINTS - 1)
        val partUp = if (cut != 0) part * mix(1.0, .3, smooth(0.0, .3, after)) else part
        val partDown = if (cut != 0) part * mix(1.0, .22, smooth(0.0, .22, after)) else part
        repeat(6) {
            p[first] = lipX
            p[first + 1] = lipY
            for (j in 1 until Drool.POINTS) if (j != cut) pull(p, first + j * 4, if (j < cut) partUp else partDown, isHeld = j == 1)
        }
    }

    /** Точка [b] и предыдущая не дальше [want]. @param isHeld предыдущую держит губа. */
    private fun pull(p: Floats, b: Int, want: Double, isHeld: Boolean) {
        val a = b - 4
        val dx = p[b] - p[a]
        val dy = p[b + 1] - p[a + 1]
        val l = length(dx, dy).orOne()
        if (l <= want) return
        val c = (l - want) / l
        val m = if (isHeld) 1.0 else .5
        p[b] -= dx * c * m
        p[b + 1] -= dy * c * m
        if (isHeld) return
        p[a] += dx * c * .5
        p[a + 1] += dy * c * .5
    }

    companion object {
        private val RUN_PLACE = doubleArrayOf(-.78, -.46, -.14, .20, .52, .82)
        private val RUN_RADIUS = doubleArrayOf(.0145, .0062, .0125, .0054, .0092, .0070)
        private val RUN_END = doubleArrayOf(.72, 1.0, .55, 1.0, .64, .85)

        /** По пять чисел на нитку: место, длина, начало, жизнь, радиус. */
        private val DROOL = doubleArrayOf(
            .10, .46, .98, .62, .0100,
            -.55, .24, 1.10, .50, .0074,
            .45, .30, 2.02, .52, .0084,
            -.12, .50, 2.98, 1.36, .0118,
            .32, .32, 3.02, .80, .0084,
            -.74, .19, 3.08, 1.40, .0072,
            .72, .25, 3.18, .62, .0076,
            .04, .24, 3.50, .80, .0080,
        )

        /** Где ручеёк поперёк подбородка на высоте [k]: он немного петляет. */
        fun runnerPlace(runners: Floats, o: Int, k: Double): Double =
            runners[o + Runner.PLACE] + .05 * sin(k * 5 + runners[o + Runner.SEED]) * k
    }
}
