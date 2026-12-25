package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Лицо с безумными глазами: куда смотрит каждый, веки, брови, рот. */
internal class CrazyFace(slot: Int) : EyedFace(slot, KIND) {

    /** Насколько вытянута голова. */
    var stretch = 0.0
        private set
    override var mouthOpen = 0.0
        private set

    // когда начинается каждая сценка и когда кончается
    private var lookFrom = 0.0
    private var rollFrom = 0.0
    private var flyFrom = 0.0
    private val rollTo get() = rollFrom + CrazyTimeline.ROLL_S
    private val flyTo get() = flyFrom + CrazyTimeline.FLY_S

    // куда глазу сейчас надо и как быстро
    private var toX = 0.0
    private var toY = 0.0
    private var haste = 0.0

    override fun shuffle(seed: Int) {
        super.shuffle(seed)
        var t = CrazyTimeline.ACT
        for (scene in ORDERS[(luck[2] * 6).toInt() % 6]) when (scene) {
            LOOK -> lookFrom = t.also { t += CrazyTimeline.LOOK_S }
            ROLL -> rollFrom = t.also { t += CrazyTimeline.ROLL_S }
            else -> flyFrom = t.also { t += CrazyTimeline.FLY_S }
        }
    }

    override fun advance(t: Double, dt: Double, width: Int, height: Int) {
        measureEyes()
        for (e in eyes) e.radius = clamp(halfGap * 2 * .415, .080, .19) * if (isLead(e)) 1.035 else .945
        swingEyes(t, dt, width.toDouble())
        for (e in eyes) lid(e, t)
        val gap = lipGap()
        val open = CrazyTimeline.jaw(t)
        drop = JAW * open * mix(1.0, .55, smooth(.02, .10, gap))
        lift = drop * .22
        // уже раскрытый рот оставляет себе свои зубы и язык
        mouthOpen = clamp(open * 2.2, 0.0, 1.0) * (1 - smooth(.030, .065, gap))
        stretch = CrazyTimeline.stretch(t)
    }

    private fun lipGap(): Double {
        val top = FaceMesh.LIP_TOP * 3
        val bottom = FaceMesh.LIP_BOTTOM * 3
        return length(landmarks[top] - landmarks[bottom], landmarks[top + 1] - landmarks[bottom + 1]) / size
    }

    private fun isLead(e: WetEye) = e.index == lead

    // ---------- взгляд

    override fun act(e: WetEye, before: Double, now: Double, h: Double, frameWidth: Double) {
        aim(e, now)
        // не ровно на границе шага: туда миг попадал бы то раньше её, то позже
        for (at in CrazyTimeline.STEPS) if (hits(at + .028, before, now)) e.kick(2.2)
        if (hits(CrazyTimeline.SHOCK, before, now)) e.kick(5.0)
        if (hits(CrazyTimeline.SLAP + .16, before, now)) e.kick(-4.0)
        e.step(h, e.keepInside(toX, size, frameWidth), toY, haste, pupil(e, now), kind.damping)
    }

    private fun look(x: Double, y: Double, haste: Double) {
        toX = x
        toY = y
        this.haste = haste
    }

    private fun aim(e: WetEye, time: Double) {
        val isLead = isLead(e)
        val t = if (isLead) time else time - .06
        val s = e.side
        when {
            t < CrazyTimeline.ACT -> look(0.0, 0.0, 62.0)
            t >= lookFrom && t < lookFrom + CrazyTimeline.LOOK_S -> askew(t - lookFrom, s, isLead)
            t >= rollFrom && t < rollTo -> {
                val turn = (t - rollFrom) / CrazyTimeline.ROLL_S * 6.2832 * (if (isLead) 1 else -1) * flip + if (isLead) 0.0 else 1.2
                look(sin(turn) * .54, -cos(turn) * .52, 70.0)
            }
            // один ловит муху, другой уставился на зрителя
            t >= flyFrom && t < flyTo -> if (isLead) hunt(t - flyFrom) else look(0.0, 0.0, 62.0)
            t < CrazyTimeline.SHOCK -> {
                val a = t - CrazyTimeline.CROSS
                look(-s * (.62 * smooth(0.0, .30, a) + .02 * sin(t * 60) * smooth(.25, .3, a)), .16 * smooth(0.0, .3, a), 50.0)
            }
            t < CrazyTimeline.PEEK -> look(s * .60, if (isLead) -.34 else -.10, 80.0)
            t < CrazyTimeline.FOCUS -> look(-s * .56, if (isLead) .02 else .10, 70.0)
            time < CrazyTimeline.SLAP + .10 -> focus(time - CrazyTimeline.FOCUS, s, isLead)
            time < CrazyTimeline.SHRINK + .02 -> look(0.0, 0.0, 70.0)
            else -> look(clamp(e.realX / .088, -.5, .5), clamp(e.realY / .088, -.5, .5), 60.0)
        }
    }

    /** Один вверх, другой вниз; потом наоборот. */
    private fun askew(a: Double, s: Double, isLead: Boolean) {
        val isFirst = a < .36
        val up = (if (isLead) -flip else flip) * if (isFirst) 1 else -1
        look(s * if (isFirst) .46 else -.30, up * .52, 62.0)
    }

    /** Муха перелетела, села, сделала круг и снова села. */
    private fun hunt(a: Double) {
        val w = if (luck[5] < .5) -1.0 else 1.0
        val buzz = sin(a * 55) * .025
        if (a < .20) {
            val h = smooth(0.0, .18, a)
            look(mix(-.50, .50, h) * w, -.46 * sin(h * 2.6) + buzz, 62.0)
        } else if (a < .36) {
            look(.50 * w, -.26 + buzz, 62.0)
        } else {
            val h = smooth(.36, .58, a)
            val turn = h * 7.4
            look(w * (.50 * cos(turn) - .1 * h), -.26 + .46 * sin(turn) + .28 * h, 70.0)
        }
    }

    /** Главный навёлся и косится на ленивого; ленивый доезжает, уплывает, его возвращают, и он снова уплывает. */
    private fun focus(a: Double, s: Double, isLead: Boolean) {
        if (isLead) return if (a > .42 && a < .64) look(-s * .58, .06, 66.0) else look(0.0, 0.0, 66.0)
        when {
            a < .10 -> look(s * .42, -flip * .50, 62.0)
            a < .30 -> {
                val k = smooth(.10, .26, a)
                look(s * .42 * (1 - k) + .03 * sin(a * 90), -flip * .50 * (1 - k), 60.0)
            }
            a < .55 -> {
                val k = smooth(.32, .42, a)
                look(s * .58 * k, .36 * k, 62.0)
            }
            a < .63 -> look(s * .02, .02, 85.0)
            else -> {
                val k = smooth(.63, .74, a)
                look(s * .56 * k, -.40 * k, 55.0)
            }
        }
    }

    private fun pupil(e: WetEye, t: Double): Double {
        if (t < .5) return .17
        val focus = CrazyTimeline.FOCUS
        val shock = CrazyTimeline.SHOCK
        val cross = CrazyTimeline.CROSS
        var p = mix(.17, .36, smooth(.52, .76, t)) + .03 * sin(t * 7 + e.index * 2)
        p = mix(p, if (isLead(e)) .20 else .66, bump(t, flyFrom, flyFrom + .25, flyTo - .05, flyTo + .1))
        p = mix(p, .62, bump(t, cross + .22, cross + .40, shock - .01, shock + .01))
        p = mix(p, .13, bump(t, shock, shock + .02, shock + .30, shock + .6))
        // ловит резкость
        p += .13 * sin((t - focus) * 21 + e.index * 2.5) * bump(t, focus, focus + .1, CrazyTimeline.SLAP - .05, CrazyTimeline.SLAP)
        return mix(p, .56, bump(t, CrazyTimeline.SLAP + .1, CrazyTimeline.SLAP + .24, CrazyTimeline.SHRINK, CrazyTimeline.SHRINK + .12))
    }

    // ---------- веки и брови

    private fun lid(e: WetEye, t: Double) {
        val isLead = isLead(e)
        val slap = CrazyTimeline.SLAP
        val shocked = CrazyTimeline.SHOCK
        val focus = CrazyTimeline.FOCUS
        e.growth = CrazyTimeline.growth(t, if (isLead) 0.0 else .025)
        e.hasBall = t >= CrazyTimeline.IN && t < CrazyTimeline.OUT
        val down = max(e.lookY, 0.0)
        val up = max(-e.lookY, 0.0)
        val live = smooth(.5, .75, t) * (1 - smooth(slap - .05, slap, t))
        val shock = bump(t, shocked - .02, shocked + .03, shocked + .30, shocked + .5)
        var u = ((if (isLead) .03 else .15) + .26 * down - .10 * up) * live * (1 - shock) + .06 * (1 - live) * smooth(.5, .7, t)
        var l = (.04 + .16 * up * live) * (1 - shock)
        // моргают не вместе
        if (isLead) u = max(max(u, wink(t, rollTo - .05)), wink(t, focus - .05))
        else u = max(max(u, wink(t, flyFrom + .26)), wink(t, focus + .04))
        val wary = bump(t, CrazyTimeline.PEEK + .04, CrazyTimeline.PEEK + .12, focus - .04, focus + .04)
        u = max(u, wary * if (isLead) .30 else .24)
        l = max(l, wary * .30)
        // щурится от усилия
        val strain = bump(t, focus + .05, focus + .2, slap - .08, slap)
        u = max(u, strain * if (isLead) .16 else .27 + .05 * sin(t * 50))
        l = max(l, strain * .26)
        val slapped = blink(t, slap + if (isLead) 0.0 else .012, .055, .065, .08)
        u = max(u, max(blink(t, 0.0, .085, .035, .10), max(slapped, blink(t, CrazyTimeline.SHRINK + .06, .09, .05, .12))))
        l = max(l, smooth(.55, 1.0, u))
        e.upperLid = clamp(u, 0.0, 1.0)
        e.lowerLid = clamp(l, 0.0, 1.0)
        val quizzical = (if (isLead) .55 else -.10) + .5 * up - .5 * down
        e.brow = (quizzical * live + shock * .9 - wary * .7 - strain * (if (isLead) .5 else .9) - slapped * 1.1) * min(e.growth, 1.0)
    }

    private fun wink(t: Double, at: Double) = blink(t, at, .065, .025, .10)

    private companion object {
        val KIND = EyeKind(damping = 1.05, up = .93, down = .87, iris = .40, vessels = .24)

        /** Насколько опускается нижняя губа. */
        const val JAW = .052

        const val LOOK = 0
        const val ROLL = 1
        const val FLY = 2
        val ORDERS = arrayOf(
            intArrayOf(LOOK, ROLL, FLY), intArrayOf(LOOK, FLY, ROLL), intArrayOf(FLY, LOOK, ROLL),
            intArrayOf(FLY, ROLL, LOOK), intArrayOf(LOOK, ROLL, FLY), intArrayOf(ROLL, LOOK, FLY),
        )
    }
}
