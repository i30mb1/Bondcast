package n7.bondcast.faces

import n7.bondcast.faces.TipsyTimeline.BLOW
import n7.bondcast.faces.TipsyTimeline.LENGTH_S
import n7.bondcast.faces.TipsyTimeline.OUT
import n7.bondcast.faces.TipsyTimeline.POP
import n7.bondcast.faces.TipsyTimeline.PUFF
import n7.bondcast.faces.TipsyTimeline.SOBER
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Как качается голова и дрожат за ней щёки. Длины — в высотах лица, оси — его же: поперёк и вниз. */
internal class TipsySway(private val face: TipsyFace) {

    // сдвиг, наклон, насколько растянута поперёк и вниз
    var x = 0.0
        private set
    var y = 0.0
        private set
    var roll = 0.0
        private set
    var wide = 0.0
        private set
    var tall = 0.0
        private set

    /** Скорость настоящей головы, высот в секунду. */
    var speed = 0.0
        private set
    val cheeks = Jelly(23.0)
    val jaw = Jelly(17.0)

    /** У края кадра качаемся меньше: край за нами не пойдёт. */
    private var room = 1.0

    // настоящая голова в прошлом кадре
    private var wasX = 0.0
    private var wasY = 0.0
    private var realX = 0.0
    private var realY = 0.0

    // её рывок на этот кадр
    private var pushX = 0.0
    private var pushY = 0.0

    // нарисованное качание шагом раньше
    private var lastX = 0.0
    private var lastY = 0.0
    private var swingX = 0.0
    private var swingY = 0.0
    private var hasSwing = false

    fun forget() {
        cheeks.forget()
        jaw.forget()
    }

    /** Лицо только что нашлось. @param from с какой секунды его считаем. */
    fun settle(from: Double, frameWidth: Double) {
        room = roomIn(frameWidth)
        wasX = face.landmarks[NOSE]
        wasY = face.landmarks[NOSE + 1]
        realX = 0.0
        realY = 0.0
        pose(from)
        lastX = swayX()
        lastY = y
        hasSwing = false
    }

    /** Новый кадр: насколько дёрнулась настоящая голова. */
    fun follow(dt: Double, frameWidth: Double) {
        room = mix(room, roomIn(frameWidth), 1 - exp(-dt * 5))
        val p = face.landmarks
        val dx = (p[NOSE] - wasX) / dt / face.size
        val dy = (p[NOSE + 1] - wasY) / dt / face.size
        wasX = p[NOSE]
        wasY = p[NOSE + 1]
        val toX = dx * face.axisX + dy * face.axisY
        val toY = dy * face.axisX - dx * face.axisY
        pushX = clamp(toX - realX, -3.0, 3.0)
        pushY = clamp(toY - realY, -3.0, 3.0)
        realX = toX
        realY = toY
        speed = length(toX, toY)
    }

    private fun roomIn(frameWidth: Double): Double {
        val left = face.landmarks[FaceMesh.EAR_LEFT * 3]
        val right = face.landmarks[FaceMesh.EAR_RIGHT * 3]
        return mix(.40, 1.0, smooth(-.02, .16, min(min(left, right), frameWidth - maxOf(left, right)) / face.size))
    }

    /** Где голова в эту секунду. */
    fun pose(t: Double) {
        val k = TipsyTimeline.tipsy(t) * room
        val v = face.way
        val a = t - .95
        x = k * .046 * sin(PACE * a) * v
        y = k * .012 * (1 - cos(PACE * 2 * a))
        roll = k * .088 * sin(PACE * a - .55) * v
        // запрокинулась для глотка
        val up = bump(t, .02, .16, .30, .52)
        y -= .020 * up
        tall = .022 * up
        roll -= .02 * v * up
        wide = 0.0
        hiccup(t, face.hiccup, 1.0, v)
        hiccup(t, face.secondHiccup, 1.25, -v)
        // встрепенулась и чуть дрожит, как солдат в строю
        val s = t - SOBER - .04
        y -= .030 * ring(s, 15.0, 7.0)
        tall += .020 * ring(s, 15.0, 6.0)
        x += .0016 * sin(t * 58) * bump(t, 3.55, 3.7, PUFF - .06, PUFF)
        val puff = bump(t, PUFF, BLOW - .06, BLOW - .01, BLOW + .03)
        wide -= .020 * puff
        tall -= .038 * puff
        y += .018 * puff
        val b = t - BLOW
        val go = burst(b, .06, 5.2)
        wide += .085 * go
        tall += .105 * go
        y += .040 * go
        roll += .040 * sin(b * 50) * go * smooth(0.0, .05, b)
        y -= .030 * ring(t - POP, 24.0, 11.0)
        tall += .020 * ring(t - POP, 24.0, 11.0)
        val end = 1 - smooth(OUT - .02, LENGTH_S - .03, t)
        x *= end
        y *= end
        roll *= end
        wide *= end
        tall *= end
    }

    private fun hiccup(t: Double, at: Double, power: Double, side: Double) {
        val b = t - at
        val before = bump(t, at - .15, at - .05, at - .02, at + .01)
        y += power * (.016 * before - .098 * ring(b, 23.0, 8.0))
        tall += power * (-.016 * before + .052 * ring(b, 25.0, 8.0))
        wide -= power * .018 * ring(b, 25.0, 8.0)
        roll += power * side * .055 * ring(b, 17.0, 6.0)
    }

    /** Щёки и подбородок висят на пружинах за головой, настоящей и нарисованной. @param share какая часть кадра — этот шаг. */
    fun step(now: Double, h: Double, share: Double) {
        pose(now)
        val toX = swayX()
        val nowX = (toX - lastX) / h
        val nowY = (y - lastY) / h
        lastX = toX
        lastY = y
        val x = pushX * share + if (hasSwing) nowX - swingX else 0.0
        val y = pushY * share + if (hasSwing) nowY - swingY else 0.0
        swingX = nowX
        swingY = nowY
        hasSwing = true
        cheeks.step(h, x, y)
        jaw.step(h, x, y)
    }

    private fun swayX() = x - roll * .25

    /** @param stiffness частота, радиан в секунду. */
    class Jelly(private val stiffness: Double) {
        var x = 0.0
            private set
        var y = 0.0
            private set
        private var speedX = 0.0
        private var speedY = 0.0

        fun forget() {
            x = 0.0
            y = 0.0
            speedX = 0.0
            speedY = 0.0
        }

        fun step(h: Double, pushX: Double, pushY: Double) {
            speedX -= pushX * .62
            speedY -= pushY * .62
            speedX += (-x * stiffness * stiffness - speedX * 2 * .17 * stiffness) * h
            speedY += (-y * stiffness * stiffness - speedY * 2 * .17 * stiffness) * h
            x += speedX * h
            y += speedY * h
            val l = length(x, y)
            if (l <= FAR) return
            x *= FAR / l
            y *= FAR / l
        }
    }

    private companion object {
        const val NOSE = FaceMesh.NOSE_BASE * 3
        const val PACE = 3.6

        /** Дальше желе не отстаёт. */
        const val FAR = .055
    }
}
