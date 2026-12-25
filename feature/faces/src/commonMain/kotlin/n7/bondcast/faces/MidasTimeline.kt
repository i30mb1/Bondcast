package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Что и когда происходит, секунды от начала показа: золото льётся на лоб, застывает статуей, статуя открывает глаза — а они живые и
 * испуганные, стук по лбу — и всё тает.
 */
internal object MidasTimeline {

    /** К этому времени нет и последней капли. */
    const val LENGTH_S = 4.98

    /** Выражение лица запоминаем здесь. */
    const val CAPTURE = 1.42

    // струя сверху: дошла до лба, кончается, кончилась, всё успокоилось
    const val HIT = .15
    const val THIN = .66
    const val DRY = .88
    const val CALM = 1.05

    /** Стук по лбу. */
    const val DING = 3.06

    /** Начало таяния. */
    const val MELT = 3.4

    // глаза открываются по одному
    private const val LEFT = 1.98
    private const val RIGHT = 2.14

    /** Застывшая маска снова становится живым лицом. */
    fun release(t: Double): Double = smooth(3.42, 3.75, t)

    /** 0 — жидкое, 1 — застыло. */
    fun solid(t: Double): Double = bump(t, 1.28, 1.80, 3.36, 3.62)

    fun solidDrips(t: Double): Double = bump(t, 1.28, 1.80, 3.35, 3.6)

    /** Путь ряби вдоль лица: быстро, потом встаёт; при таянии снова. */
    fun flow(t: Double): Double {
        val a = min(t, 1.6)
        val b = max(0.0, t - MELT)
        return .85 * (a - a * a / 3.2) + .75 * b * b
    }

    // блик застывающего металла сверху вниз
    fun sweep(t: Double): Double = mix(-.75, .85, clamp((t - 1.28) / .55, 0.0, 1.0))

    fun sweepOn(t: Double): Double = bump(t, 1.26, 1.36, 1.74, 1.84)

    fun leftLid(t: Double): Double = lid(t, LEFT)

    fun rightLid(t: Double): Double = lid(t, RIGHT)

    /** Насколько открыто веко: щёлка, рывок шире нужного, два моргания, зажмурилось от стука. */
    private fun lid(t: Double, start: Double): Double {
        val open = .10 * smooth(start - .09, start - .04, t) + .90 * smooth(start, start + .09, t) +
            .16 * bump(t, start + .04, start + .09, start + .12, start + .24)
        return open * (1 - bump(t, 2.68, 2.72, 2.74, 2.79)) * (1 - bump(t, 2.84, 2.88, 2.90, 2.95)) *
            (1 - .93 * bump(t, DING - .01, DING + .03, DING + .16, DING + .24)) * (1 + .12 * smooth(DING + .2, DING + .3, t))
    }

    /** Куда косятся глаза: влево, вправо… */
    fun gazeX(t: Double): Double = bump(t, 2.29, 2.35, 2.58, 2.66) - bump(t, 2.10, 2.15, 2.29, 2.35)

    /** …и вверх, откуда закапало. */
    fun gazeY(t: Double): Double = -bump(t, DING + .20, DING + .28, 3.60, 3.75)

    /** Насколько глаза больше и светлее настоящих. */
    fun alarm(t: Double): Double = bump(t, 1.95, 2.10, 3.45, 3.75)

    /** От стука дрожит металл, а человек внутри — нет. */
    fun shake(t: Double): Double = if (t < DING) 0.0 else sin((t - DING) * 95) * exp((DING - t) * 13)

    /** Кольцо света от стука: 0 — у лба, 1 — разошлось. */
    fun ring(t: Double): Double = clamp((t - DING) / .34, 0.0, 1.0)

    fun drift(t: Double): Double = .20 * sin(t * 1.25 + .4)
}
