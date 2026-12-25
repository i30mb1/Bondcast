package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Лицо с жвачкой: губы, искажение и пузырь, который отстаёт от головы. Длины — в высотах лица, от середины рта. */
internal class GumFace(slot: Int) : SlotFace(slot) {

    /** У соседа жвачка зеркальная. */
    val side: Double = if (slot % 2 == 0) 1.0 else -1.0

    // до уголков рта и на какой они высоте
    var left = .1
        private set
    var right = .1
        private set
    var leftDown = 0.0
        private set
    var rightDown = 0.0
        private set

    /** Линия, по которой смыкаются губы. */
    var seam = 0.0
        private set
    private var gap = 0.0

    // искажение лица: трубочка, щёки, к середине, уголки, рот
    var purse = 0.0
        private set
    var puff = 0.0
        private set
    var suck = 0.0
        private set
    var corners = 0.0
        private set
    var jaw = 0.0
        private set

    /** Точки сетки после искажения: x, y на экране. До хлопка верны только губы. */
    val points = Floats(FaceMesh.POINTS * 2)
    val normals = MeshNormals(FaceMesh.oriented)

    /** Насколько пузырь отстал от головы и как дрожит его стенка: x, y. */
    val lag = DoubleArray(2)
    val jelly = DoubleArray(2)
    private val lagSpeed = DoubleArray(2)
    private val jellySpeed = DoubleArray(2)
    private var oldX = 0.0
    private var oldY = 0.0

    val ball = GumBall()

    /** Пузырь перед самым хлопком: из него летят клочья. */
    val popped = GumBall()

    /** Пузырь на этом лице был. */
    var isPopped = false
        private set

    val isSeen: Boolean get() = isUsed && shown > 0

    override fun forget() {
        super.forget()
        lag.fill(0.0)
        jelly.fill(0.0)
        lagSpeed.fill(0.0)
        jellySpeed.fill(0.0)
        isPopped = false
    }

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        oldX = speedX
        oldY = speedY
        super.update(id, mesh, dt, isSudden)
        // чуть шире настоящего рта: край губ не должен попасть в просвет
        left = max(-across(FaceMesh.MOUTH_LEFT), .03) * 1.04
        right = max(across(FaceMesh.MOUTH_RIGHT), .03) * 1.04
        leftDown = down(FaceMesh.MOUTH_LEFT)
        rightDown = down(FaceMesh.MOUTH_RIGHT)
        val upper = down(FaceMesh.LIP_TOP)
        val lower = down(FaceMesh.LIP_BOTTOM)
        gap = max(lower - upper, 0.0)
        seam = mix(upper, lower, .28)
    }

    /** Мягкий маятник — весь пузырь, частый — его стенка. После [update]. */
    fun swing(t: Double, dt: Double) {
        val big = clamp(GumTimeline.ball(t), .05, 1.0)
        val freedom = GumTimeline.freedom(t)
        swing(0, speedX, clamp((speedX - oldX) / dt / size, -60.0, 60.0), big, dt)
        swing(1, speedY, clamp((speedY - oldY) / dt / size, -60.0, 60.0), big, dt)
        if (freedom < 1) for (c in 0..1) {
            jelly[c] *= .6 + .4 * freedom
            jellySpeed[c] *= .6 + .4 * freedom
        }
    }

    private fun swing(c: Int, speed: Double, push: Double, big: Double, dt: Double) {
        val slow = mix(30.0, 13.5, big)
        val fast = mix(46.0, 25.0, big)
        val steps = ceil(dt * 240).toInt()
        val h = dt / steps
        repeat(steps) {
            lagSpeed[c] += (-slow * slow * lag[c] - 2 * .20 * slow * lagSpeed[c] - push * .55 - speed / size * 1.6) * h
            lag[c] = clamp(lag[c] + lagSpeed[c] * h, -.16, .16)
            jellySpeed[c] += (-fast * fast * jelly[c] - 2 * .10 * fast * jellySpeed[c] - push * 1.1 - lagSpeed[c] * 6) * h
            jelly[c] = clamp(jelly[c] + jellySpeed[c] * h, -.09, .09)
        }
    }

    fun place(t: Double, warp: GumWarp) {
        if (t < GumTimeline.POP) isPopped = isSeen
        if (!isSeen) return
        // на повёрнутой голове дальнюю щёку ко рту не тянем
        val flat = mix(.42, 1.0, smooth(.45, .85, min(left, right) / max(left, right)))
        purse = GumTimeline.purse(t) * flat * shown
        puff = GumTimeline.puff(t) * shown
        suck = GumTimeline.suck(t) * shown
        jaw = clamp((GumTimeline.gap(t) - gap) * GumTimeline.gapHold(t), -.14, .14) * shown
        corners = max(.85 * purse, .85 * clamp(-jaw / .03, 0.0, 1.0))
        if (t < GumTimeline.POP) for (i in LIPS) warp.place(this, i) else for (i in 0 until FaceMesh.POINTS) warp.place(this, i)
        if (GumTimeline.isPlastered(t)) normals.measure(landmarks)
        ball.measure(this, t)
        if (t < GumTimeline.POP) popped.measure(this, t)
    }

    // точки после искажения, в осях лица
    fun lipAcross(i: Int): Double = ((points[i * 2] - x) * axisX + (points[i * 2 + 1] - y) * axisY) / size

    fun lipDown(i: Int): Double = ((points[i * 2 + 1] - y) * axisX - (points[i * 2] - x) * axisY) / size

    private companion object {
        val LIPS = intArrayOf(FaceMesh.LIP_TOP, FaceMesh.LIP_BOTTOM, FaceMesh.MOUTH_LEFT, FaceMesh.MOUTH_RIGHT)
    }
}
