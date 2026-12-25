package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Что и когда происходит, секунды от начала показа: дыра подлетает, её глотают, она катается за щеками, отрыжка. */
internal object HoleTimeline {

    /** Дальше кадр камеры как есть: [wave] к этому времени уже прошла. */
    const val LENGTH_S = 4.96

    /** Рот втягивает дыру. */
    const val BITE = 3.02

    /** Рот закрылся, дыра внутри. */
    const val SHUT = 3.60
    const val BURP = 4.22

    /** Масса: сначала гнётся фон. */
    fun birth(t: Double): Double = smooth(.04, .72, t)

    /** Потом загорается кольцо. */
    fun ignite(t: Double): Double = smooth(.0, .16, t)

    /** 0 — далеко, 1 — у головы. */
    fun near(t: Double): Double {
        val x = clamp((t - .75) / 2.05, 0.0, 1.0)
        return x * x * x * (x * (x * 6 - 15) + 10)
    }

    fun swallow(t: Double): Double {
        val x = clamp((t - BITE) / (SHUT - .06 - BITE), 0.0, 1.0)
        return x * x * (1.6 - .6 * x)
    }

    fun jaw(t: Double): Double = bump(t, 2.78, 3.06, 3.50, 3.62) * (1 + .06 * sin(t * 31)) + burpJaw(t)

    private fun burpJaw(t: Double): Double {
        if (t < BURP - .03) return 0.0
        val shake = 1 + .16 * sin((t - BURP) * 82) * (1 - smooth(BURP + .15, BURP + .5, t))
        return .62 * bump(t, BURP - .03, BURP + .05, BURP + .30, BURP + .58) * shake
    }

    /** Губы сжаты, даже если рот был приоткрыт. */
    fun pursed(t: Double): Double = bump(t, SHUT - .10, SHUT + .02, BURP - .04, BURP + .02)

    /** Щёки: надулись с перелётом, дрожат, перед отрыжкой ещё чуть-чуть. */
    fun puffed(t: Double): Double {
        val a = t - SHUT + .05
        if (a <= 0 || t > BURP + .16) return 0.0
        return (1 - exp(-a * 17) * cos(a * 25)) * (1 - smooth(BURP - .01, BURP + .11, t)) *
            (1 + .20 * bump(t, BURP - .16, BURP - .05, BURP - .02, BURP + .02))
    }

    /** Глаза навыкате. */
    fun stare(t: Double): Double = .13 * bump(t, SHUT, SHUT + .1, BURP + .05, BURP + .3)

    /** Дыра катается от щеки к щеке. */
    fun roll(t: Double): Double = sin((t - SHUT) * 13 + 1.2)

    fun rolling(t: Double): Double = bump(t, SHUT + .08, SHUT + .2, BURP - .2, BURP - .08)

    fun flash(t: Double): Double = bump(t, BURP - .02, BURP + .04, BURP + .07, BURP + .42) * (.85 + .3 * noise(t * 31, FLICKER))

    /** Пламя дрожит. */
    fun flicker(t: Double): Double = .84 + .32 * noise(t * 9, FLICKER) * noise(t * 23 + 40, FLICKER)

    /** Волна отрыжки, 0..1. */
    fun wave(t: Double): Double = clamp((t - BURP) / .68, 0.0, 1.0)

    /** Строка шума. */
    private const val FLICKER = 7
}
