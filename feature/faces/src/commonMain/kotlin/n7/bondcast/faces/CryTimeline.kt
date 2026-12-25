package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Рыдания: что и когда происходит, секунды от начала показа. Губы дрожат, три всхлипа с вдохами между ними, шмыгнул носом, надул пузырь,
 * икнул — пузырь лопнул, последняя слеза. Образец — lab/faces/shader/cry.js.
 */
internal object CryTimeline {

    const val LENGTH_S = 5.45

    /** Первый всхлип и конец последнего. */
    const val BURST = .90
    const val STOP = 3.42
    private const val SNIFF = 3.74

    /** Пузырь: надувается, икота, лопнул. */
    const val BLOW = 4.10
    private const val HICCUP = 4.60
    const val POP = 4.70
    const val LAST_TEAR = 4.84

    // всхлипы: начало, конец, сила
    val SOBS = doubleArrayOf(BURST, 1.86, 2.70)
    private val ENDS = doubleArrayOf(1.62, 2.44, STOP)
    private val FORCE = doubleArrayOf(1.0, .92, 1.12)

    /** Когда капля долетает до стекла камеры. */
    val GLASS = doubleArrayOf(BURST + .30, BURST + .52, SOBS[1] + .24, SOBS[1] + .44, SOBS[2] + .20, SOBS[2] + .36)

    /** Голос: рот настежь, глаза зажмурены. */
    fun sob(t: Double): Double {
        var m = 0.0
        for (i in SOBS.indices) m = max(m, smooth(SOBS[i] - .05, SOBS[i] + .05, t) * (1 - smooth(ENDS[i] - .10, ENDS[i] + .10, t)))
        return m
    }

    /** Толчок, с которого начинается всхлип. */
    fun heave(t: Double): Double {
        var h = 0.0
        for (i in SOBS.indices) if (t > SOBS[i]) h += FORCE[i] * tail(t - SOBS[i], 21.0, 6.0)
        return h
    }

    /** От первого всхлипа до последнего, вместе с вдохами. */
    fun storm(t: Double): Double = smooth(BURST - .05, BURST + .06, t) * (1 - smooth(STOP - .06, STOP + .20, t))

    /** Дрожь голоса внутри всхлипа. */
    fun quake(t: Double): Double = sob(t) * sin(6.2832 * 6.3 * t)

    /** Жалобное лицо до и после. */
    fun pout(t: Double): Double = clamp(
        smooth(.04, .50, t) * (1 - smooth(.74, .84, t)) + .95 * smooth(STOP + .10, STOP + .28, t) * (1 - smooth(5.10, 5.34, t)), 0.0, 1.0,
    )

    /** Вдох перед каждым всхлипом. */
    fun breath(t: Double): Double =
        maxOf(bump(t, .66, .82, BURST - .03, BURST + .02), .75 * bump(t, 1.68, 1.80, 1.82, 1.88), .85 * bump(t, 2.50, 2.63, 2.66, 2.72))

    /** Напор слёз. */
    fun power(t: Double): Double {
        var p = 0.0
        for (i in SOBS.indices) {
            val from = SOBS[i]
            val open = smooth(from - .015, from + .004, t) * (1 - smooth(ENDS[i] - .16, ENDS[i] + .06, t))
            p = max(p, FORCE[i] * open * (1 + .40 * exp(-max(t - from, 0.0) * 7)))
        }
        return p
    }

    fun sniff(t: Double): Double = bump(t, SNIFF, SNIFF + .09, SNIFF + .20, SNIFF + .32)

    fun hiccup(t: Double): Double = tail(t - HICCUP, 26.0, 9.0)

    /** Надулся, втянулся, надулся снова; икоты уже не выдержал. */
    fun bubble(t: Double): Double {
        if (t < BLOW || t >= POP) return 0.0
        return .055 * smooth(BLOW, BLOW + .16, t) - .026 * bump(t, BLOW + .17, BLOW + .25, BLOW + .25, BLOW + .36) +
            .030 * smooth(BLOW + .26, BLOW + .44, t) + .062 * smooth(HICCUP, HICCUP + .07, t)
    }

    /** Вздрогнул от хлопка. */
    fun startle(t: Double): Double = bump(t, POP, POP + .05, 4.98, 5.16)

    /** На каждом всхлипе голову клонит в другую сторону. */
    fun lean(t: Double): Double {
        var lean = 0.0
        for (i in SOBS.indices) {
            val sign = if (i % 2 == 0) 1 else -1
            lean += sign * FORCE[i] * smooth(SOBS[i] - .02, SOBS[i] + .16, t) * (1 - smooth(ENDS[i] - .05, ENDS[i] + .22, t))
        }
        return lean
    }

    /** Всхлипы кончились, а губы ещё дрожат. */
    fun shiver(t: Double): Double = .0030 * bump(t, STOP, STOP + .1, SNIFF - .05, SNIFF)

    fun blink(t: Double): Double = max(bump(t, 3.60, 3.63, 3.65, 3.70), bump(t, POP + .10, POP + .13, POP + .14, POP + .19))

    /** Глаза смотрят на пузырь. */
    fun look(t: Double): Double = bump(t, BLOW + .05, BLOW + .18, POP + .01, POP + .05)

    /** Покраснение. */
    fun red(t: Double): Double = smooth(.25, 1.1, t) * (1 - smooth(5.10, LENGTH_S - .04, t))

    /** Кожа мокрая. */
    fun wet(t: Double): Double = smooth(BURST, BURST + .5, t) * (1 - smooth(5.10, LENGTH_S - .04, t))

    /** 1 — эффект, 0 — кадр камеры. */
    fun shown(t: Double): Double = 1 - smooth(LENGTH_S - .10, LENGTH_S - .01, t)

    /** С подбородка капает. */
    fun isDripping(t: Double): Boolean = t > BURST + .38 && t < STOP + .42

    /** Насколько потоки добежали по щекам и насколько уже высохли. */
    fun run(t: Double): Double = clamp((t - BURST - .02) * 2.6, 0.0, 1.0)
    fun dry(t: Double): Double = 1 - smooth(STOP + .02, STOP + .62, t)
}

/** [CryTimeline] в этот миг: одно на все лица. */
internal class CryMood {
    var time = 0.0
        private set
    var pout = 0.0
        private set
    var sob = 0.0
        private set
    var storm = 0.0
        private set
    var breath = 0.0
        private set
    var sniff = 0.0
        private set
    var heave = 0.0
        private set
    var quake = 0.0
        private set
    var hiccup = 0.0
        private set

    /** Между всхлипами. */
    var gasp = 0.0
        private set
    var startle = 0.0
        private set
    var lean = 0.0
        private set
    var power = 0.0
        private set

    fun at(t: Double) {
        time = t
        pout = CryTimeline.pout(t)
        sob = CryTimeline.sob(t)
        storm = CryTimeline.storm(t)
        breath = CryTimeline.breath(t)
        sniff = CryTimeline.sniff(t)
        heave = CryTimeline.heave(t)
        quake = CryTimeline.quake(t)
        hiccup = CryTimeline.hiccup(t)
        gasp = storm * (1 - sob) * (1 - smooth(CryTimeline.STOP - .05, CryTimeline.STOP, t))
        startle = CryTimeline.startle(t)
        lean = CryTimeline.lean(t)
        power = CryTimeline.power(t)
    }
}
