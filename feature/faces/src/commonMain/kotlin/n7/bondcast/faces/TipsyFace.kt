package n7.bondcast.faces

import n7.bondcast.faces.TipsyTimeline.BLOW
import n7.bondcast.faces.TipsyTimeline.IN
import n7.bondcast.faces.TipsyTimeline.LAND
import n7.bondcast.faces.TipsyTimeline.OUT
import n7.bondcast.faces.TipsyTimeline.POP
import n7.bondcast.faces.TipsyTimeline.PUFF
import n7.bondcast.faces.TipsyTimeline.SHRINK
import n7.bondcast.faces.TipsyTimeline.SOBER
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Хмельное лицо: куда смотрит каждый глаз, как висят веки, и всё, что вокруг: [sway], [mime], [foam], [flecks]. */
internal class TipsyFace(slot: Int) : EyedFace(slot, KIND) {

    /** Когда икает. */
    var hiccup = 1.6
        private set
    var secondHiccup = 2.7
        private set

    /** Какой щекой улыбается: 0 — левой на картинке. */
    var smile = 0
        private set

    /** В какую сторону сначала качнётся. */
    val way: Double get() = flip

    /** Рисунок пены на губе. */
    val foamSeed: Double get() = luck[12]
    val sway = TipsySway(this)
    val mime = TipsyMime(this)
    val foam = TipsyFoam(this)
    val flecks = TipsyFlecks(this)
    override var mouthOpen = 0.0
        private set

    // только что нашлось: улыбку ещё не выбрали; а здесь — и движение начинать заново
    private var hasSmile = false
    private var isMoving = false

    // прошлый кадр и сколько прошло до этого
    private var before = 0.0
    private var span = 0.0

    // куда глазу сейчас надо и как быстро
    private var toX = 0.0
    private var toY = 0.0
    private var haste = 0.0

    override fun forget() {
        super.forget()
        hasSmile = false
        isMoving = false
        sway.forget()
        flecks.forget()
    }

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        if (lost > 0) isMoving = false
        super.update(id, mesh, dt, isSudden)
    }

    override fun shuffle(seed: Int) {
        super.shuffle(seed)
        hiccup = 1.52 + .14 * luck[4]
        secondHiccup = 2.68 + .12 * luck[6]
        flecks.shuffle(seed)
    }

    override fun advance(t: Double, dt: Double, width: Int, height: Int) {
        if (!hasSmile) chooseSmile()
        measureEyes()
        foam.measure()
        for (e in eyes) e.radius = max(clamp(halfGap * 2 * size(e, t), .05, .19), e.width * .98)
        val frameWidth = width.toDouble()
        if (!isMoving) {
            isMoving = true
            before = max(0.0, t - dt)
            sway.settle(before, frameWidth)
        }
        sway.follow(dt, frameWidth)
        span = min(t - before, LONGEST_S)
        swingEyes(t, dt, frameWidth)
        before = t
        sway.pose(t)
        for (e in eyes) {
            lid(e, t)
            e.shiver = .10 * sin(t * 6) * smooth(.5, 1.0, t)
        }
        mime.pose(t, frameWidth)
        foam.fit()
        drop = JAW * mime.jaw * mix(1.0, .45, mime.gape)
        lift = drop * .22
        // уже раскрытый рот оставляет себе свои зубы и язык
        mouthOpen = clamp(mime.jaw * 2.6, 0.0, 1.0) * (1 - smooth(.030, .065, down(FaceMesh.LIP_BOTTOM) - down(FaceMesh.LIP_TOP)))
    }

    /** Повёрнутое лицо улыбается той щекой, которую видно. */
    private fun chooseSmile() {
        hasSmile = true
        val left = across(205) - across(FaceMesh.EAR_LEFT)
        val right = across(FaceMesh.EAR_RIGHT) - across(425)
        smile = if (left > right * 1.6) 0 else if (right > left * 1.6) 1 else if (luck[3] < .5) 0 else 1
    }

    override fun stepped(before: Double, now: Double, h: Double) {
        // самый первый кадр: времени ещё не прошло
        if (h <= 0) return
        sway.step(now, h, h / span)
        flecks.launch(before, now)
    }

    private fun isLead(e: WetEye) = e.index == lead

    /** Сколько прошло с последнего раза, как икнул; до первого — меньше нуля. */
    private fun sinceHiccup(t: Double) = if (t >= secondHiccup) t - secondHiccup else t - hiccup

    // ---------- взгляд

    override fun act(e: WetEye, before: Double, now: Double, h: Double, frameWidth: Double) {
        aim(e, now)
        if (hits(hiccup, before, now)) e.kick(3.0)
        if (hits(secondHiccup, before, now)) e.kick(3.0)
        if (hits(BLOW + .12, before, now)) e.kick(3.0)
        if (hits(POP, before, now)) e.kick(3.0)
        e.step(h, e.keepInside(toX, size, frameWidth), toY, haste, pupil(e, now), kind.damping)
    }

    private fun look(x: Double, y: Double, haste: Double) {
        toX = x
        toY = y
        this.haste = haste
    }

    /** Главный глаз старается смотреть на зрителя, у другого свой вечер. Миги — не на границе шага: туда они попадали бы то раньше её, то позже. */
    private fun aim(e: WetEye, t: Double) {
        val isLead = isLead(e)
        val s = e.side
        when {
            t < .551 -> look(0.0, .10, 60.0)
            t < SOBER + if (isLead) 0.0 else .16 -> when {
                t >= hiccup && t < hiccup + HOLD || t >= secondHiccup && t < secondHiccup + HOLD -> look(0.0, 0.0, 90.0)
                isLead -> look(.10 * sin(t * 1.9 + luck[7] * 6), .12 + .05 * sin(t * 2.7), 15.0)
                else -> wander(t, s)
            }
            t < PUFF + .002 -> if (!isLead && t > 3.802 && t < 3.962) look(s * .46, .16, 24.0) else look(0.0, 0.0, if (isLead) 80.0 else 60.0)
            t < BLOW -> look(flip * .44, .16, 70.0)
            t < LAND - .02 -> look(0.0, -.10, 70.0)
            // оба на пузырь на носу
            t < POP -> look(-s * .60, .40, 44.0)
            t < POP + .05 -> look(0.0, 0.0, 110.0)
            else -> look(clamp(e.realX / .11, -.5, .5), clamp(e.realY / .11, -.5, .5), 60.0)
        }
    }

    /** Уплыл в сторону; потом в другую и медленно к носу; спохватился; покатился по кругу. */
    private fun wander(t: Double, s: Double) {
        if (t < hiccup) {
            val k = smooth(.95, 1.35, t)
            look(s * .52 * k, -.26 * flip * k + .1, 13.0)
        } else if (t < secondHiccup - .30) {
            val b = t - hiccup - HOLD
            val k = smooth(0.0, .22, b)
            val z = smooth(.24, .62, b)
            look(s * mix(.56, -.34, z) * k, (.30 * flip * mix(1.0, .2, z) + .16 * sin(3.14 * z)) * k, 12.0)
        } else if (t < secondHiccup) {
            look(-s * .06, .10, 11.0)
        } else {
            val turn = (t - secondHiccup - HOLD) * 11
            look(s * .40 * sin(turn), .10 - .34 * flip * sin(turn * .5 + .4), 26.0)
        }
    }

    private fun pupil(e: WetEye, t: Double): Double {
        val a = sinceHiccup(t)
        var p = mix(.20, .56, smooth(.45, 1.0, t)) + .035 * sin(t * 5 + e.index * 2)
        if (a > 0) p = mix(p, .20, 1 - smooth(.18, .42, a))
        p = mix(p, .38, bump(t, SOBER, SOBER + .15, PUFF, PUFF + .1))
        p = mix(p, .24, smooth(BLOW, BLOW + .05, t))
        return mix(p, .46, bump(t, LAND, LAND + .2, POP - .01, POP + .02))
    }

    /** Радиус шара в расстояниях между глазами. */
    private fun size(e: WetEye, t: Double): Double {
        val isLead = isLead(e)
        val late = if (isLead) 0.0 else .015
        var z = .312 + if (isLead) .010 else -.010
        z += started(t - hiccup - late) + started(t - secondHiccup - late)
        z += -.024 * bump(t, SOBER, SOBER + .1, PUFF, PUFF + .1) + .045 * bump(t, PUFF + .02, BLOW - .04, BLOW, BLOW + .04)
        return z + .080 * smooth(BLOW + .12, BLOW + .20, t) + .030 * ring(t - BLOW - .14, 32.0, 8.0) + .035 * ring(t - POP, 40.0, 10.0)
    }

    /** Глаз вытаращился, когда икнул. */
    private fun started(a: Double) = (if (a < .9) .100 * burst(a, .05, 4.2) else 0.0) + .030 * ring(a - .03, 34.0, 9.0)

    // ---------- веки и брови

    /** Веки тяжёлые, каждое само по себе: ленивое почти засыпает и спохватывается. */
    private fun lid(e: WetEye, t: Double) {
        val isLead = isLead(e)
        val late = if (isLead) 0.0 else .05
        val a = sinceHiccup(t)
        val k = TipsyTimeline.tipsy(t)
        val sober = bump(t, SOBER, SOBER + .10, PUFF - .02, PUFF + .05)
        e.growth = TipsyTimeline.growth(t)
        e.hasBall = t >= IN && t < OUT
        val nod = if (isLead) 0.0 else {
            bump(t, secondHiccup - .62, secondHiccup - .16, secondHiccup - .10, secondHiccup - .03) * .34 + bump(t, 1.02, 1.36, 1.40, 1.48) * .22
        }
        val sleepy = max(k, smooth(.35, .7, t) * (1 - smooth(.8, 1.2, t)) * .9)
        var u = mix(.10, if (isLead) .50 + .05 * sin(t * 2.6) else .66 + .06 * sin(t * 2.1 + 1) + nod, sleepy)
        var l = mix(.05, .30, sleepy)
        // распахнулись и опять сползают
        if (a > 0) {
            val shut = smooth(if (isLead) .22 else .17, if (isLead) .60 else .42, a)
            u *= shut
            l *= shut
        }
        // после глотка открываются не спеша
        u = max(u, (1 - smooth(.40 + late, .95 + late * 3, t)) * mix(1.0, .62, smooth(.40, .75, t)))
        if (t > SOBER) {
            val lag = smooth(SOBER + late, SOBER + .08 + late, t)
            u = mix(u, .33, lag)
            l = mix(l, .32, sober * lag)
        }
        // веко его на миг выдаёт
        if (!isLead) u = max(u, .46 * bump(t, 3.80, 3.94, 3.96, 4.00))
        val puff = bump(t, PUFF + .02, PUFF + .08, BLOW - .03, BLOW)
        val shock = smooth(BLOW + .12, BLOW + .18, t)
        u *= (1 - puff) * (1 - shock)
        l *= 1 - shock
        val push = blink(t, BLOW - .02, .045, .07, .05)
        val gulp = smooth(0.0, .09, t) * (1 - smooth(.4, .5, t))
        u = max(u, max(max(gulp, push), max(blink(t, POP + .035, .055, .13, .10), blink(t, SOBER - .06 + late, .06, .02, .07))))
        l = max(l, smooth(.55, 1.0, u))
        e.upperLid = clamp(u, 0.0, 1.0)
        e.lowerLid = clamp(l, 0.0, 1.0)
        val startled = if (a > 0) 1 - smooth(.22, .55, a) else 0.0
        e.brow = ((if (isLead) .75 else -.15) + .35 * sin(t * 2.2 + e.index * 2)) * k * (1 - startled) + 1.35 * startled * min(k * 2, 1.0) +
            .5 * bump(t, .05, .2, .5, .9) - 1.7 * sober + (if (isLead) .9 else .5) * puff - .9 * push + 1.4 * shock * (1 - smooth(POP + .04, OUT, t))
    }

    private companion object {
        val KIND = EyeKind(damping = 1.25, up = .90, down = .82, iris = .48, vessels = .34)

        /** Насколько опускается нижняя губа. */
        const val JAW = .052

        /** Сколько глаза стоят, когда икнул. */
        const val HOLD = .24

        /** Как у пружин глаз в [EyedFace]. */
        const val LONGEST_S = .12
    }
}
