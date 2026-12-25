package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Лицо, на котором нарисованы глаза и раскрыт рот. Вид задаёт, куда глаза смотрят и как играют веки. Длины — в высотах лица. */
internal abstract class EyedFace(slot: Int, val kind: EyeKind) : SlotFace(slot) {

    val eyes = Array(2) { WetEye(it) }
    val jaw = JawWarp(this)

    /** Случайности показа, 0..1. */
    protected val luck = DoubleArray(16)

    /** Номер главного глаза и в какую сторону всё начинается. */
    var lead = 0
        private set
    protected var flip = 1.0
        private set

    /** Половина расстояния между глазами. */
    var halfGap = .1
        private set

    // насколько опущена нижняя губа и поднята верхняя
    var drop = 0.0
        protected set
    var lift = 0.0
        protected set

    /** Сколько кадров собирали цвет радужки. */
    var irisFrames = 0
    private var isSettled = false
    private var time = 0.0

    // куда глазу сейчас надо и как быстро
    private var toX = 0.0
    private var toY = 0.0
    private var haste = 0.0

    override fun forget() {
        super.forget()
        irisFrames = 0
        isSettled = false
        eyes.forEach { it.forget() }
    }

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        if (lost > 0) isSettled = false
        super.update(id, mesh, dt, isSudden)
    }

    /** Новый показ — новые случайности. */
    open fun shuffle(seed: Int) {
        for (i in luck.indices) luck[i] = hash(seed + i, 31)
        lead = if (luck[0] < .5) 0 else 1
        flip = if (luck[1] < .5) -1.0 else 1.0
        for (e in eyes) e.seed = luck[8 + e.index]
    }

    protected fun measureEyes() {
        for (e in eyes) e.measure(this)
        halfGap = length(eyes[0].x - eyes[1].x, eyes[0].y - eyes[1].y) / size / 2
    }

    /** Пружины глаз частыми шагами. @param frameWidth ширина кадра в точках. */
    protected fun swingEyes(t: Double, dt: Double, frameWidth: Double) {
        if (!isSettled) {
            isSettled = true
            time = max(0.0, t - dt)
            for (e in eyes) e.settle()
        }
        for (e in eyes) e.shake(size, dt)
        val span = min(t - time, LONGEST_S)
        // при 24 и 30 к/с делится ровно; без запаса лишний шаг то был бы, то нет, и дрожь на одном и том же показе выходила бы разной
        val n = max(1, ceil(span / STEP_S - .01).toInt())
        val h = span / n
        for (i in 0 until n) {
            val now = t - span + h * (i + 1)
            for (e in eyes) act(e, now - h, now, h, frameWidth)
            stepped(now - h, now, h)
        }
        time = t
    }

    /** Один шаг глаза: решить, куда он смотрит, — [look], и позвать [follow]. */
    protected abstract fun act(e: WetEye, before: Double, now: Double, h: Double, frameWidth: Double)

    /** Куда глазу надо, в его радиусах, и как быстро. */
    protected fun look(x: Double, y: Double, haste: Double) {
        toX = x
        toY = y
        this.haste = haste
    }

    protected fun follow(e: WetEye, pupil: Double, h: Double, frameWidth: Double) =
        e.step(h, e.keepInside(toX, size, frameWidth), toY, haste, pupil, kind.damping)

    /** Веки, 0 — распахнуты: почти закрытое верхнее поднимает нижнее. */
    protected fun WetEye.close(upper: Double, lower: Double) {
        upperLid = clamp(upper, 0.0, 1.0)
        lowerLid = clamp(max(lower, smooth(.55, 1.0, upper)), 0.0, 1.0)
    }

    /** Шаг для остального, что качается на лице. */
    protected open fun stepped(before: Double, now: Double, h: Double) = Unit

    /** Кадр целиком, от точек лица до чисел. @param dt с прошлого кадра, уже в разумных пределах. */
    abstract fun advance(t: Double, dt: Double, width: Int, height: Int)

    /** Просвет рта для [MouthMask]. После [advance]. */
    abstract val mouthOpen: Double

    private companion object {
        const val STEP_S = 1.0 / 240

        /** После паузы камеры глаза не догоняют всё пропущенное. */
        const val LONGEST_S = .12
    }
}

/** Прошёл ли этот миг между шагами. */
internal fun hits(at: Double, before: Double, now: Double): Boolean = before < at && now >= at
