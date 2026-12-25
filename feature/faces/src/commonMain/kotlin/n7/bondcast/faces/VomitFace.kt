package n7.bondcast.faces

import kotlin.math.floor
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

/** Одно лицо и вся его жидкость. Место [slot] — ещё и номер плитки плёнки и точки света в видеопамяти. */
internal class VomitFace(slot: Int) : SlotFace(slot) {

    private var seed = 0

    val jaw = JawWarp(this)

    /** Точки лица с опущенной челюстью, x и y. */
    val moved get() = jaw.moved

    /** Форма лица, каким его увидели впервые: по ней лежит плёнка. */
    val canon = Floats(FaceMesh.POINTS * 2)

    /** Полуширина рта. */
    var mouth = .1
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

    /** Случайные числа — с начала: показ повторяется точь-в-точь. */
    override fun forget() {
        super.forget()
        seed = 7919 * (slot + 1)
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

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        val isNew = !isUsed
        val isBack = isUsed && lost > 0
        val fromX = x
        val fromY = y
        super.update(id, mesh, dt, isSudden)
        // нитки вернулись вместе с лицом
        if (isBack) for (i in 0 until droolPoints.size step 2) {
            droolPoints[i] += x - fromX
            droolPoints[i + 1] += y - fromY
        }
        val raw = landmarks
        mouth = length(
            raw[FaceMesh.MOUTH_RIGHT * 3] - raw[FaceMesh.MOUTH_LEFT * 3],
            raw[FaceMesh.MOUTH_RIGHT * 3 + 1] - raw[FaceMesh.MOUTH_LEFT * 3 + 1],
        ) / 2 / size * 1.02
        if (!isNew) return
        val z = middle(2)
        for (i in 0 until FaceMesh.POINTS) {
            val dx = raw[i * 3] - x
            val dy = raw[i * 3 + 1] - y
            val dz = raw[i * 3 + 2] - z
            canon[i * 2] = (dx * axisAcross[0] + dy * axisAcross[1] + dz * axisAcross[2]) / size
            canon[i * 2 + 1] = (dx * axisDown[0] + dy * axisDown[1] + dz * axisDown[2]) / size
        }
    }

    /** Насколько точка с опущенной челюстью ниже середины рта. */
    fun height(i: Int): Double = ((moved[i * 2 + 1] - y) * axisX - (moved[i * 2] - x) * axisY) / size

    /** @param drop насколько опущена нижняя губа. */
    fun place(drop: Double) = jaw.place(drop, drop * .28)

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

    private companion object {
        // пелена: место поперёк рта, задержка, порядок угасания
        val CORE_PLACE = doubleArrayOf(-.36, .38, .01, -.92, .92, -.64, .66, -.18, .20)
        val CORE_DELAY = doubleArrayOf(.0, .035, .01, .05, .02, .045, .0, .03, .02)
        val CORE_LATE = doubleArrayOf(.04, .08, .0, .20, .24, .18, .14, .02, .05)
    }
}
