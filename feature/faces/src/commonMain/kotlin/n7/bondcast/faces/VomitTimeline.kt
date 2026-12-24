package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Что и когда происходит, секунды от начала показа. Подобрано вместе с картинкой: сдвиг одного числа ломает связь рта и струи. */
internal object VomitTimeline {

    /** Конец последней капли: [fade] к этому времени уже ноль. */
    const val LENGTH_S = 5.0

    /** До первой волны свободных капель нет. */
    const val READY = .355

    /** Позже рот ничего не отдаёт. */
    const val DRY = 3.3

    /** Начала волн и сила брызг в начале каждой. */
    val GUSH = doubleArrayOf(.29, 1.41, 2.39)
    val GUSH_SIZE = doubleArrayOf(1.0, .62, .52)

    fun gush(t: Double): Double =
        min(1.1, 1.05 * bump(t, .30, .40, .92, 1.36) + .98 * bump(t, 1.42, 1.52, 1.88, 2.3) + .88 * bump(t, 2.4, 2.5, 2.78, 3.2))

    fun flow(t: Double): Double = max(gush(t), .20 * bump(t, .4, .5, 2.9, 3.25))

    /** Сплошная пелена: выходит изо рта вместе с первыми каплями. */
    fun sheet(t: Double): Double =
        1.05 * bump(t, .31, .40, .95, 1.34) + 1.0 * bump(t, 1.42, 1.51, 1.92, 2.26) + 1.0 * bump(t, 2.40, 2.49, 2.84, 3.15)

    /** Надутые щёки перед волной. */
    fun puff(t: Double): Double = bump(t, .02, .15, .18, .29) + .75 * bump(t, 1.26, 1.37, 1.41, 1.50) + .65 * bump(t, 2.25, 2.35, 2.39, 2.48)

    fun jaw(t: Double): Double =
        bump(t, .17, .32, 3.0, 3.6) * (.72 + .28 * gush(t)) *
            (1 - .5 * bump(t, 1.24, 1.35, 1.40, 1.48) - .45 * bump(t, 2.23, 2.33, 2.38, 2.46)) + .1 * bump(t, 3.3, 3.6, 4.1, 4.6)

    /** Перед первой волной тёмная масса поднимается в горле и нависает над губой. */
    fun rise(t: Double): Double = bump(t, .20, .36, .44, .56)

    fun bulge(t: Double): Double = bump(t, .27, .37, .42, .54)

    fun depths(t: Double): Double = 1 - smooth(.31, .46, t)

    /** Бледность. */
    fun queasy(t: Double): Double = bump(t, .02, .3, 3.6, 4.75)

    /** Плёнка с подбородка стекает сверху вниз, а блеск уходит раньше неё. */
    fun drain(t: Double): Double = clamp((t - 3.92) / .93, 0.0, 1.0).pow(1.25)

    fun wet(t: Double): Double = 1 - .92 * smooth(3.95, 4.5, t)

    /** Подстраховка: к этому времени всё уже стекло. */
    fun fade(t: Double): Double = 1 - smooth(4.88, 4.98, t)
}
