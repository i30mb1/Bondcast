package n7.bondcast.faces

import n7.bondcast.faces.TipsyTimeline.BLOW
import n7.bondcast.faces.TipsyTimeline.FOAM
import n7.bondcast.faces.TipsyTimeline.LAND
import n7.bondcast.faces.TipsyTimeline.LENGTH_S
import n7.bondcast.faces.TipsyTimeline.OUT
import n7.bondcast.faces.TipsyTimeline.POP
import n7.bondcast.faces.TipsyTimeline.PUFF
import n7.bondcast.faces.TipsyTimeline.SHRINK
import n7.bondcast.faces.TipsyTimeline.SOBER
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Мимика: глоток, улыбка набок, щёки, полные воздуха, выдох. Двигает кожу [brushes], остальное — числа для рта, пены и румянца. */
internal class TipsyMime(private val face: TipsyFace) {

    val brushes = TipsyBrushes(face)

    /** Насколько надуты щёки. */
    var puffed = 0.0
        private set

    /** Рот у человека и так раскрыт. */
    var gape = 0.0
        private set

    /** Насколько раскрываем мы. */
    var jaw = 0.0
        private set

    /** Губы хлопают на ветру: размах, частота поперёк, фаза, сдвиг вбок. */
    val flap = FloatArray(4)

    /** Носогубные складки. */
    var fold = 0.0
        private set
    var flush = 0.0
        private set

    // сколько пены на губе: пришло и ушло
    var foamCome = 0.0
        private set
    var foamGone = 0.0
        private set

    private var frameWidth = 0.0

    fun pose(t: Double, frameWidth: Double) {
        this.frameWidth = frameWidth
        val first = t - face.hiccup
        val second = t - face.secondHiccup
        val k = TipsyTimeline.tipsy(t)
        val sober = bump(t, SOBER + .02, SOBER + .12, PUFF - .02, PUFF + .05)
        val gulp = bump(t, .03, .13, .24, .40)
        val hiccup = burst(first, .04, 9.0) + 1.2 * burst(second, .04, 9.0)
        val smile = smooth(.62, 1.12, t) * (1 - smooth(SOBER - .02, SOBER + .10, t)) * (1 - .55 * min(hiccup, 1.0)) * (1 + .10 * sin(t * 3.1))
        gape = smooth(.025, .085, y(FaceMesh.LIP_BOTTOM) - y(FaceMesh.LIP_TOP))
        puffed = max(puff(0, t), puff(1, t))
        fold = smile
        flush = overshoot(clamp((t - .42) / .75, 0.0, 1.0), 1.4) * (1 - smooth(SHRINK - .02, LENGTH_S - .06, t))
        moveCheeks(t, k, gulp, smile, sober)
        moveMiddle(t, k, gulp, smile, sober, hiccup)
        openJaw(t, k, sober, hiccup)
        val wind = burst(t - BLOW - .01, .05, 3.4) * (1 - smooth(LAND + .06, LAND + .2, t))
        flap.put(.040 * wind, 30.0, (t - BLOW) * 62, .014 * wind * sin((t - BLOW) * 47), at = 0)
        foamCome = smooth(FOAM, .52, t)
        foamGone = .10 * smooth(0.0, .05, first) + .13 * smooth(0.0, .05, second) + 1.75 * smooth(BLOW + .01, BLOW + .13, t)
    }

    private fun x(i: Int) = face.across(i)
    private fun y(i: Int) = face.down(i)

    /** Щёки надуваются не разом, начинает та, что улыбалась, и дрожат от натуги. */
    private fun puff(i: Int, t: Double): Double {
        val late = if (i == face.smile) 0.0 else .07
        return smooth(PUFF + late, BLOW - .06, t) * (1 - smooth(BLOW, BLOW + .05, t)) * (1 + .10 * sin((t - PUFF) * 42 + i))
    }

    /** Перед тем как икнуть, набирает воздух. */
    private fun ready(t: Double) = bump(t - face.hiccup, -.14, -.04, -.01, .02) + 1.2 * bump(t - face.secondHiccup, -.15, -.04, -.01, .02)

    /** Щёки, брыли, уголки рта и яблочки щёк, по две кисти. */
    private fun moveCheeks(t: Double, k: Double, gulp: Double, smile: Double, sober: Double) {
        val end = 1 - smooth(POP, OUT + .05, t)
        val jelly = face.sway.cheeks
        val hang = face.sway.jaw
        for (i in 0..1) {
            val s = if (i == 0) -1.0 else 1.0
            val cheek = FaceMesh.CHEEKS[i]
            val corner = CORNERS[i]
            val wide = if (i == 0) x(cheek) - x(FaceMesh.EAR_LEFT) else x(FaceMesh.EAR_RIGHT) - x(cheek)
            val r = clamp(wide * 1.2, .11, .20)
            val big = (.46 * gulp + .16 * ready(t) + .82 * puff(i, t)) * max(r / .20, .86)
            val swell = big + .10 * k
            brush(
                i, .5 * (x(cheek) + x(corner)) + s * .02, .5 * (y(cheek) + y(corner)) - .01,
                jelly.x * end * .9 + s * .050 * big, jelly.y * end * .9 + .012 * k, r, .15, swell, swell * .85,
            )
            val side = JOWLS[i]
            brush(
                2 + i, mix(x(side), x(FaceMesh.LIP_TOP), .22), mix(y(side), y(FaceMesh.CHIN_TIP), .15),
                hang.x * end * .8, hang.y * end * .8 + .012 * k, r * .9, .13, .06 * k, .06 * k,
            )
            // один уголок рта уезжает к уху
            val isBig = i == face.smile
            val far = clamp(r / .19, .5, 1.0)
            brush(
                5 + i, x(corner), y(corner), s * smile * (if (isBig) .060 else .036) * far + s * .020 * sober + jelly.x * end * .4,
                smile * (if (isBig) -.108 else -.060) - .020 * sober + jelly.y * end * .4, .125, .120, 0.0, 0.0,
            )
            val apple = APPLES[i]
            val round = smile * if (isBig) .30 else .12
            brush(
                7 + i, mix(x(apple), x(corner), .30), mix(y(apple), y(corner), .22),
                s * .010 * smile, smile * if (isBig) -.022 else -.006, .105 * far, .085, round, round,
            )
        }
    }

    /** Губы, нос, подбородок, глоток на шее. */
    private fun moveMiddle(t: Double, k: Double, gulp: Double, smile: Double, sober: Double, hiccup: Double) {
        val end = 1 - smooth(POP, OUT + .05, t)
        val hangX = face.sway.jaw.x * end
        val hangY = face.sway.jaw.y * end
        val x = x(FaceMesh.LIP_TOP)
        val shut = gape * (.9 * gulp + .75 * smile + 1.6 * sober + 1.5 * puffed)
        brush(
            4, x, (y(FaceMesh.LIP_TOP) + y(FaceMesh.LIP_BOTTOM)) / 2 + .022 * (sober + puffed) * gape, hangX * .35, hangY * .25 - .006 * sober,
            .150, .100, -.62 * gulp + .42 * puffed + .10 * sober, -(shut + .10 * gulp),
        )
        val nose = overshoot(clamp((t - .50) / .55, 0.0, 1.0), 1.4) * (1 - smooth(SHRINK, OUT + .04, t))
        val landed = .10 * ring(t - LAND, 30.0, 9.0)
        brush(
            9, mix(x(TIP), x(FaceMesh.NOSE_BASE), .4), y(TIP) + .010, hangX * .30, hangY * .2, .082, .078, .36 * nose + landed, .32 * nose - landed,
        )
        val chin = y(FaceMesh.CHIN_TIP)
        brush(10, x(FaceMesh.CHIN_TIP), chin - .035, hangX * .95, hangY * .95 + .010 * k + .014 * hiccup, .20, .13, 0.0, .06 * k)
        val throat = bump(t, .16, .24, .46, .56)
        brush(
            11, x(FaceMesh.CHIN_TIP) * .8, chin + mix(.03, .36, smooth(.18, .52, t)), 0.0, .02 * throat, .105, .070, .46 * throat, .22 * throat,
        )
        // под губами тоже воздух
        brush(
            12, x, mix(y(LIP_OVER), y(FaceMesh.NOSE_BASE), .35), hangX * .3, -.010 * puffed - .008 * gulp, .10, .05,
            .10 * puffed + .22 * gulp, .30 * puffed + .25 * gulp,
        )
        brush(13, x, y(LIP_UNDER) + .015, 0.0, .008 * puffed + .006 * gulp, .10, .05, .10 * puffed + .18 * gulp, .35 * puffed + .25 * gulp)
    }

    private fun brush(
        i: Int, x: Double, y: Double, toX: Double, toY: Double, radiusX: Double, radiusY: Double, swellX: Double, swellY: Double,
    ) = brushes.set(i, x, y, toX, toY, radiusX, radiusY, swellX, swellY, frameWidth)

    private fun openJaw(t: Double, k: Double, sober: Double, hiccup: Double) {
        val open = .45 * bump(t, .42, .52, .60, .82) + (.10 + .05 * sin(t * 2.9)) * k + 1.05 * min(hiccup, 1.2) +
            1.35 * burst(t - BLOW, .05, 5.0) + .42 * bump(t, LAND, LAND + .08, POP, OUT)
        jaw = max(open * (1 - sober) * (1 - min(puffed * 1.5, 1.0)), 0.0) * (1 - smooth(SHRINK, OUT + .06, t))
    }

    private companion object {
        /** Кончик носа, над верхней губой и под нижней. */
        const val TIP = 4
        const val LIP_OVER = 0
        const val LIP_UNDER = 17
        val CORNERS = intArrayOf(61, 291)
        val JOWLS = intArrayOf(172, 397)
        val APPLES = intArrayOf(50, 280)
    }
}
