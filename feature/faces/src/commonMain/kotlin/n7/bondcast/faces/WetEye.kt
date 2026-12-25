package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/** Чем нарисованные глаза одного вида отличаются от глаз другого. */
internal class EyeKind(
    /** Затухание взгляда: меньше — сильнее проскакивает. */
    val damping: Double,
    /** Раскрытие вверх и вниз, доли радиуса. */
    val up: Double,
    val down: Double,
    /** Синус радужки большого глаза и насколько видны сосуды. */
    val iris: Double,
    val vessels: Double,
)

/**
 * Один нарисованный глаз: где настоящий, куда смотрит, как дрожит. Рисует его [EyeShaders]. Длины — в высотах лица, взгляд — в синусах
 * вдоль уголков и вниз.
 */
internal class WetEye(val index: Int) {

    /** −1 — левый на картинке. */
    val side: Double = if (index == 0) -1.0 else 1.0
    var seed = 0.0

    // настоящий глаз: середина на картинке, ось, полуширина, вверх и вниз
    var x = 0.0
        private set
    var y = 0.0
        private set
    var axisX = 1.0
        private set
    var axisY = 0.0
        private set
    var width = .1
        private set
    var up = .04
        private set
    var down = .03
        private set
    var iris = .045
        private set

    // куда смотрит человек
    var realX = 0.0
        private set
    var realY = 0.0
        private set

    // задаёт вид
    var radius = .15

    /** 0 — настоящий глаз, 1 — большой. */
    var growth = 0.0
    var upperLid = 0.0
    var lowerLid = 0.0
    var brow = 0.0
    var hasBall = false

    /** Лишняя дрожь плёнки поперёк. */
    var shiver = 0.0

    // пружины: взгляд, зрачок, болтанка от головы, дрожь
    var lookX = 0.0
        private set
    var lookY = 0.0
        private set
    var lookSpeedX = 0.0
        private set
    var lookSpeedY = 0.0
        private set
    var pupil = .3
        private set
    private var pupilSpeed = 0.0
    var slipX = 0.0
        private set
    var slipY = 0.0
        private set
    private var slipSpeedX = 0.0
    private var slipSpeedY = 0.0
    var wobble = 0.0
        private set
    private var wobbleSpeed = 0.0

    /** Скорость головы, её высот в секунду. */
    var headX = 0.0
        private set
    var headY = 0.0
        private set
    private var wasX = 0.0
    private var wasY = 0.0

    fun forget() {
        lookX = 0.0
        lookY = 0.0
        lookSpeedX = 0.0
        lookSpeedY = 0.0
        pupil = .3
        pupilSpeed = 0.0
        slipX = 0.0
        slipY = 0.0
        slipSpeedX = 0.0
        slipSpeedY = 0.0
        wobble = 0.0
        wobbleSpeed = 0.0
        headX = 0.0
        headY = 0.0
        shiver = 0.0
    }

    fun measure(face: SlotFace) {
        val p = face.landmarks
        val m = MARKS[index]
        val a = m[0] * 3
        val b = m[1] * 3
        val long = length(p[b] - p[a], p[b + 1] - p[a + 1]).orOne()
        axisX = (p[b] - p[a]) / long
        axisY = (p[b + 1] - p[a + 1]) / long
        x = (p[a] + p[b]) / 2
        y = (p[a + 1] + p[b + 1]) / 2
        width = max(long / 2 / face.size * 1.13, .035)
        up = max(-(lid(p, m, 2)) / 3 / face.size * 1.18 + .002, .012)
        down = max(lid(p, m, 5) / 3 / face.size * 1.18 + .003, .010)
        val l = m[9] * 3
        val r = m[10] * 3
        iris = clamp(length(p[l] - p[r], p[l + 1] - p[r + 1]) / 2 / face.size, .028, .058)
        val c = m[8] * 3
        realX = ((p[c] - x) * axisX + (p[c + 1] - y) * axisY) / face.size
        realY = ((p[c + 1] - y) * axisX - (p[c] - x) * axisY) / face.size
    }

    /** Сумма трёх точек века, вниз от оси глаза, в точках картинки. */
    private fun lid(p: Floats, marks: IntArray, from: Int): Double {
        var sum = 0.0
        for (i in from until from + 3) sum += (p[marks[i] * 3 + 1] - y) * axisX - (p[marks[i] * 3] - x) * axisY
        return sum
    }

    /** Лицо только что нашлось: откуда оно взялось — не рывок. */
    fun settle() {
        wasX = x
        wasY = y
        headX = 0.0
        headY = 0.0
    }

    /** Рывок головы толкает мокрое содержимое. После [measure]. */
    fun shake(size: Double, dt: Double) {
        val toX = (x - wasX) / dt / size
        val toY = (y - wasY) / dt / size
        val pushX = soft(toX - headX)
        val pushY = soft(toY - headY)
        wasX = x
        wasY = y
        headX = toX
        headY = toY
        slipSpeedX -= pushX * .9
        slipSpeedY -= pushY * .9
        wobbleSpeed += (abs(pushX) + abs(pushY)) * .35
    }

    /** Мелкая тряска не в счёт. */
    private fun soft(x: Double) = if (abs(x) < .25) 0.0 else clamp(x - sign(x) * .25, -4.0, 4.0)

    /** Толчок дрожи. */
    fun kick(speed: Double) {
        wobbleSpeed += speed
    }

    /**
     * Шаг пружин. Дрожь от [kick] — до него.
     *
     * @param toX @param toY куда тянет взгляд, насколько быстро — [haste]
     */
    fun step(h: Double, toX: Double, toY: Double, haste: Double, toPupil: Double, damping: Double) {
        lookSpeedX += ((toX - lookX) * haste * haste - damping * haste * lookSpeedX) * h
        lookSpeedY += ((toY - lookY) * haste * haste - damping * haste * lookSpeedY) * h
        lookX += lookSpeedX * h
        lookY += lookSpeedY * h
        pupilSpeed += ((toPupil - pupil) * 1500 - 34 * pupilSpeed) * h
        pupil = clamp(pupil + pupilSpeed * h, .10, .74)
        wobbleSpeed += (-wobble * 1500 - wobbleSpeed * 13) * h
        wobble = clamp(wobble + wobbleSpeed * h, -.10, .10)
        slipSpeedX += (-slipX * 1300 - slipSpeedX * 11) * h
        slipSpeedY += (-slipY * 1300 - slipSpeedY * 11) * h
        slipX = clamp(slipX + slipSpeedX * h, -.09, .09)
        slipY = clamp(slipY + slipSpeedY * h, -.09, .09)
    }

    /** У края кадра взгляд за край не уходит. */
    fun keepInside(toX: Double, size: Double, frameWidth: Double): Double {
        val ball = radius * size * 1.05
        return clamp(toX, clamp((size * .055 - x) / ball, -.62, .2), clamp((frameWidth - size * .055 - x) / ball, -.2, .62))
    }

    companion object {
        /** Уголки, по три точки верхнего и нижнего века, середина радужки, её бока. */
        private val MARKS = arrayOf(
            intArrayOf(33, 133, 160, 159, 158, 144, 145, 153, 468, 469, 471),
            intArrayOf(362, 263, 385, 386, 387, 380, 374, 373, 473, 474, 476),
        )

        /** Середина радужки. */
        val IRIS = intArrayOf(468, 473)
    }
}
