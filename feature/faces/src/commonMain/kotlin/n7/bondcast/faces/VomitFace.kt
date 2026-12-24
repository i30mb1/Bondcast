package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Прядь: постоянные, затем сглаженная скорость выхода вдоль лица, вбок и вниз. */
internal object Strand {
    const val PLACE = 0
    const val LAYER = 1
    const val SEED = 2
    const val SIZE_K = 3
    const val DELAY = 4
    const val WILD = 5
    const val LATE = 6
    const val TAPER = 7
    const val SPEED = 8
    const val SIDE = 9
    const val DOWN = 10
    const val STRIDE = 11

    const val COUNT = 24

    /** Первые — тяжёлая пелена, остальные — тонкие нити. */
    const val CORE = 9
}

/** Узел пряди. Глубина и [VZ] растут к зрителю — наоборот, чем у точек лица. */
internal object Knot {
    const val X = 0
    const val Y = 1
    const val Z = 2
    const val VX = 3
    const val VY = 4
    const val VZ = 5

    /** Радиус при рождении. */
    const val R = 6

    /** Длина куска при рождении: по ней сохраняется объём. */
    const val LENGTH = 7
    const val BORN = 8
    const val AGE = 9
    const val COLOR = 10

    /** Не ноль — соединён с соседом постарше. */
    const val LINK = 11
    const val RANDOM = 12

    /** Радиус комка или 0. */
    const val LUMP = 13

    /** Вид кусочка еды 1..3 или 0. */
    const val FOOD = 14
    const val STRIDE = 15

    /** Узлов в кольце одной пряди. */
    const val COUNT = 48
}

/** Ручеёк на подбородке. Место вдоль него: 0 — губа, 1 — край подбородка. */
internal object Runner {
    const val PLACE = 0
    const val K = 1
    const val WAIT = 2
    const val V = 3
    const val R = 4
    const val END = 5
    const val SEED = 6
    const val COLOR = 7
    const val AGAIN = 8

    /** Когда пойдёт последний раз. */
    const val LAST = 9
    const val IS_LAST = 10
    const val IS_GONE = 11
    const val FARTHEST = 12
    const val FILL = 13
    const val STRIDE = 14
    const val COUNT = 6
}

/** Нитка слюны с губы. */
internal object Drool {
    const val PLACE = 0
    const val LENGTH = 1
    const val AT = 2
    const val LIFE = 3
    const val R = 4
    const val COLOR = 5
    const val SEED = 6
    const val IS_LIVE = 7

    /** Номер точки, где порвалась, или 0. */
    const val CUT = 8
    const val CUT_AT = 9
    const val IS_DEAD = 10
    const val STRIDE = 11
    const val COUNT = 8

    /** Точек в нитке; у точки x, y и прежние x, y. */
    const val POINTS = 13
}

/**
 * Одно лицо и вся его жидкость. Место [slot] — ещё и номер плитки плёнки и точки света в видеопамяти.
 *
 * Длины здесь — в высотах лица [size], поэтому далёкое и близкое лицо выглядят одинаково.
 */
internal class VomitFace(val slot: Int) {

    private var seed = 0

    /** [ArtFace.id]; без [isUsed] ничего не значит. */
    var id = 0
        private set
    var isUsed = false
        private set

    /** Секунд с тех пор, как лицо пропало. */
    var lost = 0.0
        private set

    /** 1 — лицо в кадре; пропало — рот закрывается, плёнка и бледность сходят, а не висят в воздухе. */
    var shown = 1.0
        private set

    val landmarks = Floats(Face.MESH_POINTS * 3)

    /** Те же точки с опущенной челюстью, x и y. */
    val moved = Floats(FaceMesh.POINTS * 2)

    /** Форма лица, каким его увидели впервые: по ней лежит плёнка. */
    val canon = Floats(FaceMesh.POINTS * 2)

    // середина рта, сейчас и в прошлом кадре
    var x = 0.0
        private set
    var y = 0.0
        private set
    var lastX = 0.0
        private set
    var lastY = 0.0
        private set

    /** Высота лица, от точки 10 до 152. */
    var size = 1.0
        private set

    // ось поперёк лица на экране; ось вниз — (−axisY, axisX)
    var axisX = 1.0
        private set
    var axisY = 0.0
        private set

    // нормаль лица
    var normalX = 0.0
        private set
    var normalY = 0.0
        private set
    var normalZ = 1.0
        private set

    // скорость головы, пикселей в секунду
    var speedX = 0.0
        private set
    var speedY = 0.0
        private set

    /** Полуширина рта; остальные мерки рта — для искажения, см. [measureMouth]. */
    var mouth = .1
        private set
    var mouthLeft = 0.0
        private set
    var mouthRight = 0.0
        private set
    var cornerLeft = 0.0
        private set
    var cornerRight = 0.0
        private set
    var seam = 0.0
        private set
    var widenLeft = 0.0
        private set
    var widenRight = 0.0
        private set

    /** Низ раскрытого рта. */
    var lipLow = 0.0

    /** Место жидкости в кадре: слева, сверху, справа, снизу. */
    val box = Floats(4)

    val knots = Floats(Strand.COUNT * Knot.COUNT * Knot.STRIDE)

    /** Самый новый узел пряди, сколько их живых и сколько вышло подряд. */
    val head = IntArray(Strand.COUNT)
    val alive = IntArray(Strand.COUNT)
    val run = IntArray(Strand.COUNT)
    val strands = Floats(Strand.COUNT * Strand.STRIDE)

    val runners = Floats(Runner.COUNT * Runner.STRIDE)
    val drools = Floats(Drool.COUNT * Drool.STRIDE)
    val droolPoints = Floats(Drool.COUNT * Drool.POINTS * 4)
    var isChinReady = false
    var nextLump = 0.0
    var nextFood = 0.0

    init {
        forget()
    }

    /** Место снова свободно. Случайные числа — с начала: показ повторяется точь-в-точь. */
    fun forget() {
        seed = 7919 * (slot + 1)
        isUsed = false
        lost = 0.0
        shown = 1.0
        x = 0.0
        y = 0.0
        lastX = 0.0
        lastY = 0.0
        speedX = 0.0
        speedY = 0.0
        lipLow = 0.0
        knots.clear()
        head.fill(0)
        alive.fill(0)
        run.fill(0)
        strands.clear()
        runners.clear()
        drools.clear()
        droolPoints.clear()
        isChinReady = false
        nextLump = 0.0
        nextFood = 0.0
        // пелена лежит рядом, а нити разбросаны золотым сечением: первые сколько угодно из них ровно закрывают ширину
        for (i in 0 until Strand.COUNT) {
            val isCore = i < Strand.CORE
            val o = i * Strand.STRIDE
            strands[o + Strand.PLACE] = if (isCore) CORE_PLACE[i] else ((i - Strand.CORE) * .61803 + .3 + .1 * random()) % 1.0 * 2 - 1
            strands[o + Strand.LAYER] = if (isCore) .35 + .3 * random() else random()
            strands[o + Strand.SEED] = random() * 100
            strands[o + Strand.SIZE_K] = if (isCore) .85 + .35 * random() else .34 * (1 - random() * .93).pow(-.42)
            strands[o + Strand.DELAY] = if (isCore) CORE_DELAY[i] + .01 * random() else .05 + .07 * random()
            strands[o + Strand.WILD] = random()
            strands[o + Strand.LATE] = CORE_LATE[i % Strand.CORE]
            strands[o + Strand.TAPER] = 4 + random() * 7
        }
    }

    /** mulberry32. Порядок вызовов менять нельзя: от него зависит весь рисунок брызг. */
    fun random(): Double {
        seed += 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return (t xor (t ushr 14)).toShare()
    }

    /** Насколько далеко нос другого лица, в высотах этого. */
    fun distanceTo(mesh: FloatArray): Double {
        val o = FaceMesh.NOSE * 3
        return length(mesh[o] - landmarks[o], mesh[o + 1] - landmarks[o + 1]) / size
    }

    /** @param isSudden лицо появилось посреди показа: рот открываем плавно. @param dt секунд с прошлого кадра, как есть. */
    fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        this.id = id
        mesh.copyInto(landmarks.raw, 0, 0, landmarks.size)
        val raw = landmarks
        // поперёк — от уха до уха
        var xx = raw[FaceMesh.EAR_RIGHT * 3] - raw[FaceMesh.EAR_LEFT * 3]
        var xy = raw[FaceMesh.EAR_RIGHT * 3 + 1] - raw[FaceMesh.EAR_LEFT * 3 + 1]
        var xz = raw[FaceMesh.EAR_RIGHT * 3 + 2] - raw[FaceMesh.EAR_LEFT * 3 + 2]
        val xl = length(xx, xy, xz).orOne()
        xx /= xl
        xy /= xl
        xz /= xl
        // вниз — от лба к подбородку, под прямым углом к первой
        var yx = raw[FaceMesh.CHIN_TIP * 3] - raw[FaceMesh.FOREHEAD * 3]
        var yy = raw[FaceMesh.CHIN_TIP * 3 + 1] - raw[FaceMesh.FOREHEAD * 3 + 1]
        var yz = raw[FaceMesh.CHIN_TIP * 3 + 2] - raw[FaceMesh.FOREHEAD * 3 + 2]
        size = length(yx, yy, yz).orOne()
        val k = yx * xx + yy * xy + yz * xz
        yx -= xx * k
        yy -= xy * k
        yz -= xz * k
        val yl = length(yx, yy, yz).orOne()
        yx /= yl
        yy /= yl
        yz /= yl
        normalX = xz * yy - xy * yz
        normalY = xx * yz - xz * yx
        normalZ = xy * yx - xx * yy
        val e = length(xx, xy).orOne()
        axisX = xx / e
        axisY = xy / e
        follow(middle(0), middle(1), dt)
        mouth = length(
            raw[FaceMesh.MOUTH_RIGHT * 3] - raw[FaceMesh.MOUTH_LEFT * 3],
            raw[FaceMesh.MOUTH_RIGHT * 3 + 1] - raw[FaceMesh.MOUTH_LEFT * 3 + 1],
        ) / 2 / size * 1.02
        if (!isUsed) {
            shown = if (isSudden) 0.0 else 1.0
            val z = middle(2)
            for (i in 0 until FaceMesh.POINTS) {
                val dx = raw[i * 3] - x
                val dy = raw[i * 3 + 1] - y
                val dz = raw[i * 3 + 2] - z
                canon[i * 2] = (dx * xx + dy * xy + dz * xz) / size
                canon[i * 2 + 1] = (dx * yx + dy * yy + dz * yz) / size
            }
        }
        isUsed = true
        shown = min(1.0, shown + dt / RETURN_S)
        lost = 0.0
    }

    private fun middle(axis: Int): Double = (
        landmarks[FaceMesh.MOUTH_LEFT * 3 + axis] + landmarks[FaceMesh.MOUTH_RIGHT * 3 + axis] +
            landmarks[FaceMesh.LIP_TOP * 3 + axis] + landmarks[FaceMesh.LIP_BOTTOM * 3 + axis]
        ) / 4

    private fun follow(toX: Double, toY: Double, dt: Double) {
        val isBack = isUsed && lost > 0
        if (isBack) for (i in 0 until droolPoints.size step 2) {
            droolPoints[i] += toX - x
            droolPoints[i + 1] += toY - y
        }
        // вернулось в другом месте — это не рывок головы
        lastX = if (isUsed && !isBack) x else toX
        lastY = if (isUsed && !isBack) y else toY
        x = toX
        y = toY
        speedX = (x - lastX) / dt
        speedY = (y - lastY) / dt
    }

    /** Лица в кадре нет: оно стоит, где было. */
    fun hold(dt: Double) {
        lost += dt
        shown = max(0.0, shown - dt / FADE_S)
        lastX = x
        lastY = y
        speedX = 0.0
        speedY = 0.0
    }

    /** Точка в осях лица. */
    private fun across(i: Int): Double = ((landmarks[i * 3] - x) * axisX + (landmarks[i * 3 + 1] - y) * axisY) / size

    private fun down(i: Int): Double = ((landmarks[i * 3 + 1] - y) * axisX - (landmarks[i * 3] - x) * axisY) / size

    /** Насколько точка с опущенной челюстью ниже середины рта. */
    fun height(i: Int): Double = ((moved[i * 2 + 1] - y) * axisX - (moved[i * 2] - x) * axisY) / size

    /** Уголки рта мерим с каждой стороны отдельно, и насколько зона может расширяться под ними, не задев край лица. */
    private fun measureMouth() {
        mouthLeft = max(-across(FaceMesh.MOUTH_LEFT), .02) * 1.03
        mouthRight = max(across(FaceMesh.MOUTH_RIGHT), .02) * 1.03
        cornerLeft = down(FaceMesh.MOUTH_LEFT)
        cornerRight = down(FaceMesh.MOUTH_RIGHT)
        seam = (down(FaceMesh.LIP_TOP) + down(FaceMesh.LIP_BOTTOM)) / 2
        var left = .3
        var right = .3
        val oval = FaceMesh.OVAL
        for (i in oval.indices) {
            val a = oval[i]
            val b = oval[(i + 1) % oval.size]
            val ya = down(a) - EDGE_Y
            val yb = down(b) - EDGE_Y
            if (ya * yb > 0 || ya == yb) continue
            val at = mix(across(a), across(b), ya / (ya - yb))
            if (at < 0) left = -at else right = at
        }
        widenLeft = clamp((left * .82 - mouthLeft) / EDGE_Y, .05, 1.15)
        widenRight = clamp((right * .82 - mouthRight) / EDGE_Y, .05, 1.15)
    }

    /** То же искажение челюсти, что в шейдере, но для точек. @param drop насколько опущена нижняя губа. */
    fun place(drop: Double) {
        measureMouth()
        for (i in 0 until FaceMesh.POINTS) {
            val qx = across(i)
            val at = abs(qx)
            val isRight = qx >= 0
            val w = if (isRight) mouthRight else mouthLeft
            val t = min(at / w, 1.0)
            val line = mix(seam, if (isRight) cornerRight else cornerLeft, t * t)
            var q = down(i) - line
            // у закрытого рта губы на пиксель заходят друг за друга
            if (FaceMesh.LIP[i] == 1) q = min(q, -.0005)
            if (FaceMesh.LIP[i] == 2) q = max(q, .0005)
            if (q > 0) q += drop * lipShift(at, q, w, if (isRight) widenRight else widenLeft, .04, .42)
            else q -= drop * .28 * lipShift(at, -q, w, 1.0, .02, .15)
            val qy = line + q
            moved[i * 2] = x + (qx * axisX - qy * axisY) * size
            moved[i * 2 + 1] = y + (qx * axisY + qy * axisX) * size
        }
    }

    /**
     * Путь от внутреннего края нижней губы через подбородок.
     *
     * @param l −1..1 поперёк. @param k 0 — внутренний край, .14 — край губы, 1 — линия челюсти.
     * @param from [canon] для плёнки или [moved] для экрана
     */
    fun path(l: Double, k: Double, from: Floats, out: Floats) {
        val isLip = k < .14
        val t = if (isLip) k / .14 else (k - .14) / .86
        along(if (isLip) FaceMesh.LOWER_IN else FaceMesh.LOWER_OUT, .5 + l * .41, from, out)
        val upX = out[0]
        val upY = out[1]
        along(if (isLip) FaceMesh.LOWER_OUT else FaceMesh.CHIN, .5 + l * (if (isLip) .41 else .34), from, out)
        out[0] = mix(upX, out[0], t)
        out[1] = mix(upY, out[1], t)
    }

    private fun along(ids: IntArray, at: Double, from: Floats, out: Floats) {
        val n = ids.size - 1
        val i = floor(at * n).toInt().coerceIn(0, n - 1)
        val t = clamp(at * n - i, 0.0, 1.0)
        val a = ids[i] * 2
        val b = ids[i + 1] * 2
        out[0] = mix(from[a], from[b], t)
        out[1] = mix(from[a + 1], from[b + 1], t)
    }

    /** Узел пряди [i] в [knots]; [j] — сколько отсчитать назад от самого нового. */
    fun knot(i: Int, j: Int): Int = (i * Knot.COUNT + (head[i] - j + Knot.COUNT) % Knot.COUNT) * Knot.STRIDE

    companion object {
        /** Лицо пропало — рот закрывается за это время. Слежение и само держит его до того 0,3 с. */
        private const val FADE_S = .3
        private const val RETURN_S = .15

        /** Высота под ртом, на которой меряем ширину лица. */
        private const val EDGE_Y = .05

        // пелена: место поперёк рта, задержка, порядок угасания
        private val CORE_PLACE = doubleArrayOf(-.36, .38, .01, -.92, .92, -.64, .66, -.18, .20)
        private val CORE_DELAY = doubleArrayOf(.0, .035, .01, .05, .02, .045, .0, .03, .02)
        private val CORE_LATE = doubleArrayOf(.04, .08, .0, .20, .24, .18, .14, .02, .05)

        /** Какая доля раскрытия достаётся точке: тот же профиль, что в шейдере. */
        private fun lipShift(x: Double, y: Double, w: Double, k: Double, a: Double, b: Double): Double {
            val g = x / (w + y * k)
            val e = max(0.0, 1 - g * g)
            return e * e * (3 - 2 * e) * (1 - smooth(a, b, y))
        }
    }
}
