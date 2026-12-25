package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Настоящий глаз плачущего и откуда из него течёт. Длины — в высотах лица, [toX] и [toY] — на экране. */
internal class CryEye(val index: Int) {

    /** −1 — левый на картинке. */
    val side = if (index == 0) -1.0 else 1.0

    // середина, ось, полуширина, вверх и вниз, глубина от ушей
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
    var up = .03
        private set
    var down = .02
        private set
    var depth = 0.0
        private set

    // откуда течёт: сейчас и в прошлом кадре
    var toX = 0.0
    var toY = 0.0
    var fromX = 0.0
        private set
    var fromY = 0.0
        private set
    var speedX = 0.0
        private set
    var speedY = 0.0
        private set

    fun measure(f: SlotFace) {
        val left = CORNERS[index * 2]
        val right = CORNERS[index * 2 + 1]
        val ax = f.across(left)
        val ay = f.down(left)
        val bx = f.across(right)
        val by = f.down(right)
        val l = length(bx - ax, by - ay).orOne()
        axisX = (bx - ax) / l
        axisY = (by - ay) / l
        x = (ax + bx) / 2
        y = (ay + by) / 2
        width = max(l / 2 * 1.12, .035)
        up = max(-lid(f, UPPER[index]) * 1.08, .008)
        down = max(lid(f, LOWER[index]) * 1.08, .006)
        depth = (f.landmarks[(if (index == 1) 374 else 145) * 3 + 2] - f.earZ) / f.size
    }

    /** Насколько веко в среднем ниже оси глаза. */
    private fun lid(f: SlotFace, points: IntArray): Double {
        var sum = 0.0
        for (i in points) sum += (f.down(i) - y) * axisX - (f.across(i) - x) * axisY
        return sum / points.size
    }

    /** Лицо только что появилось: рывка нет. */
    fun settle() {
        keep()
        speedX = 0.0
        speedY = 0.0
    }

    fun hurry(dt: Double, limit: Double) {
        speedX = clamp((toX - fromX) / dt, -limit, limit)
        speedY = clamp((toY - fromY) / dt, -limit, limit)
    }

    fun keep() {
        fromX = toX
        fromY = toY
    }

    private companion object {
        val CORNERS = intArrayOf(33, 133, 362, 263)
        val UPPER = arrayOf(intArrayOf(160, 159, 158), intArrayOf(385, 386, 387))
        val LOWER = arrayOf(intArrayOf(144, 145, 153), intArrayOf(380, 374, 373))
    }
}

/** Числа одного лица для [CryShaders.FACE], порядок в каждом описан там. */
internal class CryUniforms {
    val origin = FloatArray(4)
    val axis = FloatArray(4)
    val lips = FloatArray(4)
    val mouth = FloatArray(4)
    val chin = FloatArray(4)
    val head = FloatArray(4)
    val roll = FloatArray(2)
    val browRight = FloatArray(4)
    val browLeft = FloatArray(4)
    val brows = FloatArray(4)
    val nose = FloatArray(4)
    val look = FloatArray(4)
    val cry = FloatArray(4)

    // по четыре на глаз
    val place = FloatArray(8)
    val real = FloatArray(8)
    val drawn = FloatArray(8)
    val extra = FloatArray(8)
}

/**
 * Плачущее лицо: что делают голова, рот, брови, нос и глаза. Картинку искажает шейдер по [uniforms], то же самое с точками делает [move] —
 * чтобы вода текла по уже искажённому лицу. Длины — в высотах лица.
 */
internal class CryFace(slot: Int, dice: CryDice) : SlotFace(slot) {

    val uniforms = CryUniforms()
    val eyes = Array(2) { CryEye(it) }
    val normals = MeshNormals(HeadShape.SKIN)

    /** Точки сетки после искажения, x и y на экране. */
    val moved = Floats(FaceMesh.POINTS * 2)
    val tears = CryTears(this, dice)

    /** Случайности показа, 0..1. */
    val luck = DoubleArray(8)
    var seed = 0
        private set

    // где лицо побывало: там капель на стекле не будет
    var mostLeft = 1e9
        private set
    var mostRight = -1e9
        private set

    // пузырь на экране
    var bubbleX = 0.0
        private set
    var bubbleY = 0.0
        private set
    var bubbleSize = 0.0
        private set

    // губы на картинке
    private var lipUp = 0.0
    private var lipLow = 0.0

    // голова: сдвиг, растяжение, наклон
    private var shiftX = 0.0
    private var shiftY = 0.0
    private var widen = 0.0
    private var lengthen = 0.0
    private var roll = 0.0

    /** Куда опущена нижняя губа. */
    private var jaw = 0.0

    // ответ move
    var movedX = 0.0
        private set
    var movedY = 0.0
        private set

    val isSeen: Boolean get() = isUsed && shown > 0

    override fun forget() {
        super.forget()
        mostLeft = 1e9
        mostRight = -1e9
        tears.dry()
    }

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        // вернулось в другом месте — это не рывок головы
        if (lost > 0) tears.isStarted = false
        super.update(id, mesh, dt, isSudden)
        mostLeft = min(mostLeft, x)
        mostRight = max(mostRight, x)
    }

    fun shuffle(show: Int) {
        seed = show + slot * 977
        for (i in luck.indices) luck[i] = hash(i + 1, seed * 7919 + 31)
    }

    /** Кадр целиком. @param dt с прошлого кадра, уже в разумных пределах. */
    fun advance(mood: CryMood, dt: Double, width: Int, height: Int) {
        measure()
        moveHead(mood, width)
        moveMouth(mood)
        uniforms.brows.put(
            .058 * maxOf(mood.pout, mood.sob, mood.gasp * .9) + .012 * mood.breath + .012 * mood.startle,
            .021 * max(mood.pout * .8, mood.sob),
            .95 * mood.sob + .45 * mood.pout * (1 - mood.startle),
            mood.sob * (1 - .10 * abs(mood.quake)) + .8 * mood.breath + .60 * mood.sniff,
        )
        uniforms.nose.put(
            across(TIP), down(TIP), 1.35 * mood.sniff + mood.sob * (.30 + .12 * mood.quake) + .25 * max(mood.hiccup, 0.0),
            .90 * mood.sob + .10 * mood.quake + .75 * mood.breath + .25 * mood.sniff,
        )
        uniforms.cry.put(
            CryTimeline.red(mood.time), maxOf(mood.pout * .9 * (1 - .6 * mood.startle), mood.sob * .55, mood.gasp * .9),
            CryTimeline.wet(mood.time), CryTimeline.shown(mood.time),
        )
        moveEyes(mood)
        for (i in 0 until FaceMesh.POINTS) {
            move(across(i), down(i))
            moved[i * 2] = movedX
            moved[i * 2 + 1] = movedY
        }
        for (e in eyes) {
            move(e.x + e.side * .004, e.y + e.down * .35)
            e.toX = movedX
            e.toY = movedY
        }
        tears.advance(mood.time, dt, width, height)
    }

    private fun measure() {
        normals.measure(landmarks)
        for (e in eyes) e.measure(this)
        lipUp = down(FaceMesh.LIP_TOP)
        lipLow = down(FaceMesh.LIP_BOTTOM)
        uniforms.origin.put(x, y, size, down(FaceMesh.CHIN_TIP))
        uniforms.axis.put(
            axisX, axisY, max(-across(FaceMesh.MOUTH_LEFT), .02) * 1.03, max(across(FaceMesh.MOUTH_RIGHT), .02) * 1.03,
        )
        uniforms.lips.put(lipUp, lipLow, down(FaceMesh.MOUTH_LEFT), down(FaceMesh.MOUTH_RIGHT))
        brow(uniforms.browRight, 0)
        brow(uniforms.browLeft, 4)
    }

    /** @param from откуда в [BROWS]: два внутренних конца, два наружных. */
    private fun brow(into: FloatArray, from: Int) = into.put(
        (across(BROWS[from]) + across(BROWS[from + 1])) / 2, (down(BROWS[from]) + down(BROWS[from + 1])) / 2,
        (across(BROWS[from + 2]) + across(BROWS[from + 3])) / 2, (down(BROWS[from + 2]) + down(BROWS[from + 3])) / 2,
    )

    private fun moveHead(mood: CryMood, width: Int) {
        val t = mood.time
        // голова во весь кадр не размахивает, а чуть растёт: иначе у края было бы пусто
        val tight = smooth(.72, 1.0, size / width)
        shiftX = (.006 * sin(t * 47) * mood.sob + .012 * sin(t * 5.3 + luck[1] * 6) * mood.storm) * (1 - .5 * tight)
        shiftY = -.034 * mood.breath + .046 * mood.heave - .022 * mood.sob + .021 * mood.quake - .040 * mood.sniff +
            .005 * sin(t * 31) * mood.pout * .3 - .034 * mood.hiccup
        widen = -.022 * mood.breath + .014 * mood.heave - .012 * mood.sniff + .055 * tight * mood.storm
        lengthen = .050 * mood.breath - .050 * mood.heave + .030 * mood.sob - .016 * mood.quake + .040 * mood.sniff + .030 * mood.hiccup
        val lean = if (luck[0] < .5) -mood.lean else mood.lean
        roll = .052 * lean * (1 - .55 * tight) + .010 * sin(t * 25) * mood.sob + .020 * mood.hiccup * (if (luck[5] < .5) -1 else 1)
        uniforms.head.put(shiftX, shiftY, widen, lengthen)
        uniforms.roll[0] = roll.toFloat()
        uniforms.roll[1] = (.0105 * mood.sob + .003 * mood.gasp).toFloat()
    }

    /** Свой рот → поджат и вывернут → вопль; между всхлипами прикрыт и дрожит. */
    private fun moveMouth(mood: CryMood) {
        val startle = mood.startle
        val middle = (lipUp + lipLow) / 2
        val wail = max(mood.sob, .30 * mood.gasp * (1 - mood.breath * .7))
        val tight = clamp(maxOf(mood.pout * (1 - .35 * startle), mood.breath, mood.gasp) + mood.sniff * .3, 0.0, 1.0) * (1 - wail)
        // уже раскрытому рту раскрываться меньше
        val room = mix(1.0, .66, smooth(.03, .12, max(lipLow - lipUp, 0.0)))
        var wide = mix(1.0, .90 - .10 * startle, tight)
        var up = mix(lipUp, middle - .014 - .010 * startle, tight)
        var low = mix(lipLow, middle - .013 + .018 * startle, tight)
        var curve = mix(1.0, .8, tight)
        var corners = .032 * tight * (1 - startle) - .016 * mood.sniff
        up = mix(up, lipUp - .048 - .010 * mood.quake, wail)
        low = mix(low, lipLow + (.162 + .024 * mood.quake + .035 * mood.heave) * room, wail)
        wide = mix(wide, 1.42 + .04 * mood.quake, wail)
        curve = mix(curve, .42, wail)
        corners = mix(corners, .058, wail)
        up -= .026 * mood.sniff + .006 * mood.hiccup
        jaw = max(low, up + .0005)
        uniforms.mouth.put(wide, up, jaw, curve)
        val tremble = (.0024 * tight * smooth(.2, .7, mood.time) + .0036 * wail + CryTimeline.shiver(mood.time) + .0016 * mood.gasp) *
            (1 - .6 * mood.sniff) * (1 - startle)
        uniforms.chin.put(corners, .54 * tight + .30 * wail, tremble, smooth(.05, .5, wail))
    }

    private fun moveEyes(mood: CryMood) {
        val t = mood.time
        val startle = mood.startle
        val wide = clamp(max(mood.pout, .80 * mood.gasp * (1 - mood.breath)), 0.0, 1.0)
        val shut = clamp(max(.93 * mood.sob * (1 - .05 * mood.quake), mood.breath) + .50 * mood.sniff, 0.0, .97)
        val closed = clamp(max(shut, CryTimeline.blink(t) * .95), 0.0, 1.0)
        // пузырь сидит в одной ноздре
        val nostril = if (luck[6] < .5) RIGHT_NOSTRIL else LEFT_NOSTRIL
        val x = (across(nostril[0]) + across(nostril[1])) / 2
        val y = (down(nostril[0]) + down(nostril[1]) + down(nostril[2])) / 3 + .004
        val bubble = CryTimeline.bubble(min(t, CryTimeline.POP - .001)) * (1 + .03 * sin(t * 60))
        move(x + (if (luck[6] < .5) -bubble else bubble) * .30, y + bubble * .88)
        bubbleX = movedX
        bubbleY = movedY
        bubbleSize = bubble * size
        val look = CryTimeline.look(t)
        for (e in eyes) {
            val o = e.index * 4
            val isOn = smooth(0.0, .15, max(wide, closed))
            val line = max(e.down, .018)
            val up = mix(e.up, max(e.up * 1.18, .062) * (1 + .12 * startle), wide * (1 + .05 * sin(t * 9)))
            val down = mix(e.down, max(e.down * 1.15, .038) * (1 + .10 * startle), wide)
            uniforms.place.put(e.x, e.y, e.axisX, e.axisY, at = o)
            uniforms.real.put(e.width * (1 + .12 * closed), e.up, e.down, (.004 + .20 * (e.up + e.down)) * isOn, at = o)
            uniforms.drawn.put(
                mix(e.width * (1 + .12 * wide), e.width * 1.10, closed), mix(up, -line * .55, closed), mix(down, line * .62, closed),
                mix(1.0, .72, wide * (1 - closed)), at = o,
            )
            uniforms.extra.put(
                .30 * wide * (1 - closed) + .08 * startle - .10 * mood.sob, smooth(.45, .9, closed) * .95,
                clamp(smooth(.18, .74, t) * wide * .75 + .30 * bump(t, 4.2, 4.5, 5.0, 5.2), 0.0, 1.0) * (1 - closed),
                clamp(smooth(.05, .35, t), 0.0, 1.0) * smooth(.02, .4, wide) * (1 - closed), at = o,
            )
            // оба смотрят на пузырь
            val gx = x - e.x
            val gy = y + bubble - e.y
            val l = length(gx, gy).orOne()
            uniforms.look[e.index * 2] = (look * gx / l * e.width * .55).toFloat()
            uniforms.look[e.index * 2 + 1] = (look * gy / l * (e.up + e.down) * .15).toFloat()
        }
    }

    /** Куда попадёт точка лица после искажения: ответ — в [movedX] и [movedY], на экране. */
    fun move(across: Double, down: Double) {
        val x = across + shiftX + across * widen * .8 + roll * (.65 - down)
        val y = down + shiftY + (down + .25) * lengthen * .8 + roll * across + dropAt(across, down)
        movedX = screenX(x, y)
        movedY = screenY(x, y)
    }

    /** Насколько вместе с челюстью опускается кожа. */
    private fun dropAt(across: Double, down: Double): Double {
        val d = down - lipLow
        return if (d <= 0) 0.0 else (jaw - lipLow) * smooth(0.0, .20, d + .06) * (1 - smooth(.25, .58, abs(across)))
    }

    private companion object {
        const val TIP = 4
        val BROWS = intArrayOf(55, 107, 105, 63, 285, 336, 334, 293)
        val RIGHT_NOSTRIL = intArrayOf(97, 98, 2)
        val LEFT_NOSTRIL = intArrayOf(326, 327, 2)
    }
}
