package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.min

/**
 * Злость: что и когда происходит, секунды от начала показа. Кровь поднимается к макушке, трижды бьёт пар из ушей и носа, щёки раздуваются,
 * рык с огнём, рот захлопнулся — тишина, моргание, колечко дыма, копоть осыпается. Образец — lab/faces/shader/rage.js.
 */
internal object RageTimeline {

    const val LENGTH_S = 5.45

    /** Лицо красное целиком. */
    const val FULL = 1.10

    /** Три удара пара: от и до. */
    val JETS = doubleArrayOf(1.20, 1.58, 1.72, 2.08, 2.20, 2.62)

    const val HOLD = 2.62
    const val ROAR = 2.80
    const val FIRE = 2.99

    /** Рот закрылся. */
    const val SHUT = 3.70
    const val CALM = 3.84
    const val BLINK = 3.98
    const val RING = 4.26

    /** Копоть осыпается: от и до. */
    const val FALL = 4.62
    const val CLEAN = 5.06

    fun steam(t: Double): Double {
        var p = 0.0
        for (i in 0 until 6 step 2) p = max(p, bump(t, JETS[i], JETS[i] + .04, JETS[i + 1] - .10, JETS[i + 1]) * (.72 + .14 * i))
        return min(p, 1.25)
    }

    /** Насколько рот раскрыт рыком; с перелётом. */
    fun roar(t: Double): Double = if (t < ROAR) 0.0 else back(step(ROAR, ROAR + .13, t), 2.0) * (1 - smooth(SHUT - .16, SHUT + .04, t))

    fun fire(t: Double): Double = bump(t, FIRE, FIRE + .07, FIRE + .36, FIRE + .56)

    /** Показ проявился, а к концу кадр снова как из камеры. */
    fun shown(t: Double): Double = smooth(0.0, .05, t) * (1 - smooth(LENGTH_S - .06, LENGTH_S - .005, t))

    /** От 0 до 1 ровно. */
    fun step(a: Double, b: Double, x: Double): Double = clamp((x - a) / (b - a), 0.0, 1.0)

    /** Ступенька с перелётом [k]. */
    fun back(x: Double, k: Double = 1.9): Double = (x - 1).let { 1 + (k + 1) * it * it * it + k * it * it }
}
