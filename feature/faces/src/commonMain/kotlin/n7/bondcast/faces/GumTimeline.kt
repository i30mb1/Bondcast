package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow

/** Что и когда происходит, секунды от начала показа: три вдоха, хлопок, рот тянет и жуёт прилипшее, втягивает обратно. */
internal object GumTimeline {

    /** После этого — чистый кадр. */
    const val LENGTH_S = 5.0

    /** Между губ показался комок. */
    const val START = .30
    const val POP = 2.5

    /** Столько рвётся стенка пузыря и ложится на лицо. */
    const val TEAR_S = .30

    /** Лицо снова чистое, остался комок во рту. */
    const val CLEAN = 4.9

    /** Последний комок между губ. */
    private const val LUMP = 4.36
    private const val LUMP_GONE = 4.78
    private const val SLURP = 4.22

    /** Перед самым хлопком всё замирает. */
    const val FROZEN = 2.42

    fun isBall(t: Double): Boolean = t > START && t <= POP || t > LUMP && t < LUMP_GONE

    fun isTorn(t: Double): Boolean = t > POP && t < POP + TEAR_S

    fun isPlastered(t: Double): Boolean = t > POP && t < CLEAN

    /** Последний комок, а не пузырь. */
    fun isLump(t: Double): Boolean = t > 4

    /** Выдох: быстро, потом всё слабее. */
    private fun breath(t: Double, a: Double, b: Double): Double {
        val x = clamp((t - a) / (b - a), 0.0, 1.0)
        return 1 - (1 - x).pow(2.4) * cos(x * 1.2)
    }

    /** Радиус пузыря, доля самого большого. */
    fun ball(t: Double): Double =
        .10 * smooth(START, .46, t) + .27 * breath(t, .46, .92) + .28 * breath(t, 1.04, 1.52) + .35 * breath(t, 1.62, 2.26)

    fun lump(t: Double): Double = .130 * bump(t, LUMP, 4.50, 4.64, LUMP_GONE)

    fun ballShown(t: Double): Double =
        if (isLump(t)) smooth(LUMP, 4.42, t) * (1 - smooth(4.72, LUMP_GONE, t)) else smooth(START, START + .05, t)

    /** Тень пузыря на лице. */
    fun shadow(t: Double): Double = if (t < 4) 1 - smooth(POP + .02, POP + .20, t) else 1.0

    fun tremble(t: Double): Double = .011 * bump(t, 2.16, 2.30, 2.36, FROZEN)

    fun ballTime(t: Double): Double = min(t, FROZEN)

    /** 0 — пузырь замер. */
    fun freedom(t: Double): Double = 1 - smooth(2.36, FROZEN, t)

    /** Надутые щёки; меньше нуля — втянутые. */
    fun puff(t: Double): Double =
        bump(t, .02, .26, .44, .86) + .62 * bump(t, .90, 1.03, 1.16, 1.50) + .72 * bump(t, 1.48, 1.61, 1.80, 2.20) +
            .35 * bump(t, 2.24, 2.34, 2.49, 2.54) - .35 * bump(t, 2.50, 2.55, 2.57, 2.70) - .55 * bump(t, 4.22, 4.38, 4.56, 4.76) +
            .30 * bump(t, 4.70, 4.80, 4.84, 4.97)

    /** Губы трубочкой. */
    fun purse(t: Double): Double = bump(t, .05, .30, 2.49, 2.56) + .9 * bump(t, 4.16, 4.36, 4.66, 4.94)

    /** Лицо тянется ко рту. */
    fun suck(t: Double): Double = bump(t, 4.20, 4.40, 4.58, 4.84)

    /** Каким должен быть просвет между губ, в высотах лица. */
    fun gap(t: Double): Double = when {
        t < 2.48 -> mix(.010, .055, smooth(.30, .5, t))
        t < 4.1 -> mix(.055, .125, smooth(2.48, 2.60, t)) - .085 * smooth(2.78, 3.06, t) + .070 * smooth(3.10, 3.36, t) -
            .078 * smooth(3.48, 3.72, t) + .062 * smooth(3.76, 3.98, t)
        else -> mix(.094, .040, smooth(4.12, 4.36, t)) * (1 - smooth(4.62, 4.74, t))
    }

    /** Насколько [gap] сильнее настоящего просвета. */
    fun gapHold(t: Double): Double = bump(t, .03, .28, 4.78, 4.95)

    /** Прилипшая жвачка расползлась по лицу. */
    fun reveal(t: Double): Double = smooth(POP + .02, POP + .24, t)

    /** Утекла обратно в рот. */
    fun slurp(t: Double): Double = clamp((t - SLURP) / .58, 0.0, 1.0)

    /** Рот закрылся, и плёнка между губ стала новой. */
    fun isWebNew(t: Double): Boolean = t > 3.06

    fun webWear(t: Double): Double =
        if (isWebNew(t)) .17 + .55 * clamp((t - 3.10) / 1.0, 0.0, 1.0) else .06 + .80 * clamp((t - 2.56) / .5, 0.0, 1.0).pow(.8)

    fun webBorn(t: Double): Double = smooth(2.545, 2.59, t)

    fun webShown(t: Double): Double = 1 - smooth(4.42, 4.56, t)
}
