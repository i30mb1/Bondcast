package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.sin

/**
 * Что и когда происходит, секунды от начала показа: глаза надуваются в три толчка, каждый живёт своей жизнью, сходятся к носу, пугаются,
 * долго ловят резкость, шлепок — и веки закрываются над настоящими.
 */
internal object CrazyTimeline {

    /** Дальше кадр уже чистый. */
    const val LENGTH_S = 5.45

    /** Шары появились под закрытыми веками. */
    const val IN = .10
    val STEPS = doubleArrayOf(.12, .27, .42)
    private val WEIGHTS = doubleArrayOf(.40, .30, .30)

    /** Глаза играют: врозь, кругом, за мухой. Порядок у каждого лица свой. */
    const val ACT = .76
    const val LOOK_S = .66
    const val ROLL_S = .50
    const val FLY_S = .72

    const val CROSS = ACT + LOOK_S + ROLL_S + FLY_S
    const val SHOCK = CROSS + .64
    const val PEEK = SHOCK + .32
    const val FOCUS = PEEK + .32
    const val SLAP = FOCUS + .74
    const val SHRINK = 5.05

    /** Веки закрыты, за ними снова настоящие глаза. */
    const val OUT = 5.22

    /** 0 — настоящий глаз, 1 — большой. @param late насколько этот глаз отстаёт. */
    fun growth(t: Double, late: Double): Double {
        var g = 0.0
        for (i in 0..2) g += WEIGHTS[i] * jump(t - STEPS[i] - late, 40.0, 13.0)
        g += .11 * ring(t - SHOCK, 34.0, 9.0) - .10 * bump(t, SLAP, SLAP + .07, SLAP + .10, SLAP + .16) + .07 * ring(t - SLAP - .16, 36.0, 11.0)
        g += .07 * bump(t, SHRINK - .10, SHRINK - .01, SHRINK, SHRINK + .05)
        return g * (1 - smooth(SHRINK, OUT - .01, t))
    }

    /** Насколько вытянута голова: качается от каждого толчка. */
    fun stretch(t: Double): Double {
        var y = -.028 * bump(t, .02, .09, .10, .16)
        for (i in 0..2) y += .024 * ring(t - STEPS[i], 30.0, 11.0)
        y += .050 * ring(t - SHOCK, 27.0, 8.0) - .040 * bump(t, SLAP, SLAP + .07, SLAP + .10, SLAP + .17) + .024 * ring(t - SLAP - .16, 30.0, 10.0)
        y -= .030 * ring(t - OUT + .04, 30.0, 12.0)
        return y * (1 - smooth(LENGTH_S - .10, LENGTH_S - .01, t))
    }

    /** Насколько раскрыт рот. */
    fun jaw(t: Double): Double {
        var j = .45 * jump(t - STEPS[0], 26.0, 12.0) + .25 * jump(t - STEPS[1], 26.0, 12.0) + .30 * jump(t - STEPS[2], 26.0, 12.0)
        j += .10 * sin(t * 5.2) * bump(t, .8, 1.2, 3.4, 3.7) - .25 * bump(t, CROSS + .02, CROSS + .30, SHOCK - .02, SHOCK + .02) +
            .75 * ring(t - SHOCK, 15.0, 4.5)
        j *= 1 - .45 * smooth(FOCUS, FOCUS + .2, t)
        return max(j, 0.0) * (1 - .9 * bump(t, SLAP, SLAP + .06, SLAP + .12, SLAP + .24)) * (1 - smooth(SHRINK, OUT + .06, t))
    }

    /** Под конец эффект сходит в чистый кадр. */
    fun shown(t: Double): Double = 1 - smooth(LENGTH_S - .06, LENGTH_S - .005, t)

    /** Комната в отражениях чуть плывёт. */
    fun drift(t: Double): Double = .06 * sin(t * 1.25 + .4)
}
