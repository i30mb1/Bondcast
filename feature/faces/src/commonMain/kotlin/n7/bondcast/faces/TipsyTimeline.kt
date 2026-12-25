package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.sin

/**
 * Что и когда происходит, секунды от начала показа: глоток, пенные усы, тёплые щёки, сонные глаза, два раза икает, притворяется трезвым,
 * надувает щёки и сдувает пену, последний пузырь садится на нос и лопается. Когда икает, у каждого показа своё: [TipsyFace].
 */
internal object TipsyTimeline {

    /** Дальше кадр уже чистый. */
    const val LENGTH_S = 5.32

    /** Шары появились под закрытыми веками. */
    const val IN = .10
    const val FOAM = .16
    const val SOBER = 3.22
    const val PUFF = 4.10
    const val BLOW = 4.36

    /** Пузырь сел на нос. */
    const val LAND = 4.64
    const val POP = 4.97
    const val SHRINK = 5.04

    /** Веки закрыты, за ними снова настоящие глаза. */
    const val OUT = 5.17

    /** Насколько развезло. */
    fun tipsy(t: Double): Double = smooth(.75, 1.25, t) * (1 - smooth(SOBER, SOBER + .14, t))

    /** 0 — настоящие глаза, 1 — нарисованные. */
    fun growth(t: Double): Double = smooth(IN + .02, IN + .22, t) * (1 - smooth(SHRINK, OUT - .01, t))

    /** Под конец эффект сходит в чистый кадр. */
    fun shown(t: Double): Double = 1 - smooth(LENGTH_S - .06, LENGTH_S - .005, t)

    /** Комната в отражениях чуть плывёт. */
    fun drift(t: Double): Double = .06 * sin(t * 1.25 + .4)
}

/** Быстро поднялось за [up] и медленно опало. */
internal fun burst(t: Double, up: Double, d: Double): Double = if (t <= 0) 0.0 else if (t < up) smooth(0.0, up, t) else exp(-(t - up) * d)

/** От нуля до единицы с небольшим перелётом. */
internal fun overshoot(x: Double): Double {
    val u = clamp(x, 0.0, 1.0) - 1
    return 1 + 2.4 * u * u * u + 1.4 * u * u
}
