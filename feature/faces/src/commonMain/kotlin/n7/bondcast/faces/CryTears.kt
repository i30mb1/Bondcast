package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Случайные числа показа, одни на всех: тот же показ — те же брызги. Порядок вызовов — как в образце. */
internal class CryDice {
    private var show = 0
    private var next = 0

    fun start(show: Int) {
        this.show = show
        next = FIRST
    }

    fun next(): Double = hash(next++, show * 7919 + 31)

    private companion object {
        /** Меньшие номера заняты [CryFace.luck]. */
        const val FIRST = 25
    }
}

/** Гладкий шум по одной оси, 0..1. */
internal fun wobble(x: Double, k: Int): Double {
    val left = floor(x)
    val f = x - left
    val i = left.toInt()
    return mix(hash(i, k), hash(i + 1, k), f * f * (3 - 2 * f))
}

/**
 * Вода одного лица: две струи из глаз — нити точек в свободном полёте, капли от них и с подбородка. Рисует её [CryWater].
 *
 * X и Y — точки экрана в плоскости головы от места (середина кадра, [horizon]), y вниз; глубина — в высотах лица, растёт от зрителя, 0 — уши.
 */
internal class CryTears(private val face: CryFace, private val dice: CryDice) {

    /** По [NODE] чисел: место, скорость, толщина, когда вылетела, 1 — летит. Нить — кольцо из [NODES], [head] — самая новая. */
    val nodes = Floats(2 * STRANDS * NODES * NODE)
    val head = IntArray(2 * STRANDS)

    /** По [DROP] чисел: место, скорость, радиус, возраст, случайное, 1 — упала. */
    val drops = Floats(MAX_DROPS * DROP)
    var dropCount = 0
        private set

    /** Где потоки сходят с подбородка, по [END] на поток: x, y на экране, насколько это место видно. */
    val ends = Floats(4 * END)

    /** Мерка воды и линия, на которую смотрит камера. Меняются плавно: летящая вода не дёргается вместе с головой. */
    var size = 1.0
        private set
    var horizon = 0.0
        private set
    var time = 0.0
        private set
    var isStarted = false

    private var width = 0
    private var height = 0

    /** Вода ушедшего лица в воздухе не висит. */
    fun dry() {
        isStarted = false
        time = 0.0
        dropCount = 0
        nodes.clear()
        head.fill(0)
        ends.clear()
    }

    fun advance(t: Double, dt: Double, width: Int, height: Int) {
        this.width = width
        this.height = height
        val eyeLine = (face.landmarks[EYE_LEFT * 3 + 1] + face.landmarks[EYE_RIGHT * 3 + 1]) / 2 - .13 * face.size
        size = mix(size, face.size, if (isStarted) 1 - exp(-dt * 6) else 1.0)
        horizon = mix(horizon, eyeLine, if (isStarted) 1 - exp(-dt * 2.2) else 1.0)
        if (!isStarted) {
            isStarted = true
            time = max(0.0, t - dt)
            for (e in face.eyes) e.settle()
        }
        for (e in face.eyes) e.hurry(dt, 9 * face.size)
        val span = min(t - time, LONGEST_S)
        val before = t - span
        drip(t, before)
        // лопнул и во время паузы: кадр подлиннее воды не касается, а брызги видны
        if (hits(CryTimeline.POP, time, t) && t - CryTimeline.POP < SPRAY_S) pop()
        val n = max(1, (span / STEP_S).roundToInt())
        val h = span / n
        for (i in 1..n) step(h, before + h * i, i.toDouble() / n)
        time = t
        for (e in face.eyes) e.keep()
    }

    private fun add(x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double, r: Double) {
        if (dropCount >= MAX_DROPS) return
        val o = dropCount++ * DROP
        drops[o] = x
        drops[o + 1] = y
        drops[o + 2] = z
        drops[o + VX] = vx
        drops[o + VY] = vy
        drops[o + VZ] = vz
        drops[o + RADIUS] = r
        drops[o + AGE] = 0.0
        drops[o + SEED] = dice.next()
        drops[o + DEAD] = 0.0
    }

    // ---------- подбородок и пузырь

    /** Четыре места, у каждого свой ритм: целая часть — номер капли, дробная — насколько набухла. */
    fun dripAt(k: Int, t: Double): Double = (t - CryTimeline.BURST - .34) * (4.6 + 1.1 * hash(k, face.seed)) + hash(k, face.seed + 3)

    private fun drip(t: Double, before: Double) {
        if (!CryTimeline.isDripping(t)) return
        val s = face.size
        val sway = face.eyes[0].speedX * .5
        for (k in 0..3) {
            val drop = floor(dripAt(k, t))
            if (ends[k * END + 2] <= .3 || drop <= floor(dripAt(k, before))) continue
            val r = .0105 + .0085 * hash(k + drop.toInt() * 5, face.seed)
            val x = ends[k * END] - width / 2.0
            val y = ends[k * END + 1] - horizon
            add(x, y + r * s, -.02, sway, .25 * s, -.1, r)
            for (j in 0..1) add(x + (dice.next() - .5) * .01 * s, y - j * .012 * s, -.02, sway, .1 * s, -.1, .003 + .003 * dice.next())
        }
    }

    private fun pop() {
        val s = face.size
        for (k in 0 until 16) {
            val a = dice.next() * 6.283
            val v = .5 + .9 * dice.next()
            add(
                face.bubbleX - width / 2.0 + cos(a) * face.bubbleSize * .95, face.bubbleY - horizon + sin(a) * face.bubbleSize * .95, -.05,
                cos(a) * v * s, (sin(a) * v - .5) * s, -.3 * dice.next(), .0016 + .0038 * dice.next().pow(2),
            )
        }
    }

    // ---------- струи

    /** @param part какая доля кадра прошла к концу шага. */
    private fun step(h: Double, now: Double, part: Double) {
        moveNodes(h, now)
        moveDrops(h)
        if (now > CryTimeline.BURST - .02 && now < CryTimeline.STOP + .06) {
            // после движения: новая точка начинается ровно там, где глаз сейчас
            for (e in face.eyes) emit(e, now, part)
        }
        forgetFallen()
    }

    private fun moveNodes(h: Double, now: Double) {
        val low = (height - horizon) * 1.15 + .1 * size
        for (i in 0 until 2 * STRANDS * NODES) {
            val o = i * NODE
            if (nodes[o + STATE] != 1.0) continue
            val e = face.eyes[if (i < STRANDS * NODES) 0 else 1]
            val age = now - nodes[o + BORN]
            // дуга идёт за головой, а дальний конец меньше: оттого она и качается
            val ride = mix(.95, .35, smooth(0.0, .40, age)) * h
            nodes[o + VY] += G * size * h
            nodes[o] += e.speedX * ride + nodes[o + VX] * h
            nodes[o + 1] += e.speedY * ride * .6 + nodes[o + VY] * h
            nodes[o + 2] += nodes[o + VZ] * h
            // падающая половина теряет капли
            if (age > .16 && dice.next() < 1.1 * h) add(
                nodes[o], nodes[o + 1], nodes[o + 2], nodes[o + VX] + (dice.next() - .5) * .7 * size, nodes[o + VY] * (.8 + .3 * dice.next()),
                nodes[o + VZ], .0022 + .0085 * dice.next().pow(2.4),
            )
            if (nodes[o + 1] > low || age > .62) nodes[o + STATE] = 0.0
        }
    }

    private fun moveDrops(h: Double) {
        val low = (height - horizon) * 1.2 + .1 * size
        for (i in 0 until dropCount) {
            val o = i * DROP
            drops[o + VY] += G * size * h * .85
            drops[o] += drops[o + VX] * h
            drops[o + 1] += drops[o + VY] * h
            drops[o + 2] += drops[o + VZ] * h
            drops[o + AGE] += h
            if (drops[o + 1] > low || drops[o + AGE] > 2) drops[o + DEAD] = 1.0
        }
    }

    private fun forgetFallen() {
        var n = 0
        for (i in 0 until dropCount) {
            val o = i * DROP
            if (drops[o + DEAD] != 0.0) continue
            if (n != i) drops.raw.copyInto(drops.raw, n * DROP, o, o + DROP)
            n++
        }
        dropCount = n
    }

    /** Новая точка каждой нити одного глаза. */
    private fun emit(e: CryEye, t: Double, part: Double) {
        val s = size
        val p = CryTimeline.power(t) * smooth(.3, .9, face.shown)
        if (p < .03) return
        var fresh = 9.0
        for (from in CryTimeline.SOBS) if (t >= from - .02) fresh = t - from
        // всхлип начинается сразу в полную силу: медленные первые точки вытянулись бы в копьё
        if (fresh < .03 && p < .85) return
        // не ровно .05: это граница шага
        val isFirst = fresh < .0495
        val burst = 1 + .22 * exp(-max(fresh, 0.0) * 8)
        val x = mix(e.fromX, e.toX, part) - width / 2.0
        val y = mix(e.fromY, e.toY, part) - horizon
        // дуга летит вбок и к зрителю, насколько хватает кадра
        val space = (if (e.side > 0) width - e.toX else e.toX) / s
        val wide = smooth(.30, .80, space)
        val wave = sin(t * 7.6 + e.index * 1.9 + face.luck[2] * 6)
        val ripple = sin(t * 12.7 + e.index * 2.6 + face.luck[3] * 6)
        val reach = mix(min(space * 1.2, .60), min(space * .80, 1.10), wide) * (1 + .10 * wave) * mix(.6, 1.0, min(p, 1.0)) * burst
        val apex = clamp(min(mix(.24, .20, wide), e.toY / s * .62), .06, .30) * (1 + .05 * ripple + .03 * sin(39.6 * t)) * min(p * p, 1.7) * burst
        val fall = max((height - horizon - y) / s, .7)
        val vy = -sqrt(2 * G * apex)
        val flight = -vy / G + sqrt(2 * (apex + fall) / G)
        val vx = e.side * reach / flight
        val vz = -mix(1.15, .80, wide) / flight
        for (j in 0 until STRANDS) {
            val id = e.index * STRANDS + j
            head[id] = (head[id] + 1) % NODES
            val o = (id * NODES + head[id]) * NODE
            val a = j.toDouble() / (STRANDS - 1) * 2 - 1
            val isCore = isCore(j)
            val n1 = wobble(t * 17, id * 3 + face.seed) - .5
            val n2 = wobble(t * 15, id * 3 + 1 + face.seed) - .5
            val n3 = wobble(t * 23, id * 3 + 2 + face.seed)
            // выжимается по всей линии век
            val off = a * e.width * .56 * s
            val sag = (max(e.down, .018) * .62 * (1 - .75 * a * a) - e.down * .35) * s
            val loose = if (isCore) .07 else .17
            nodes[o] = x + off * face.axisX - sag * face.axisY
            nodes[o + 1] = y + off * face.axisY + sag * face.axisX
            nodes[o + 2] = e.depth - .05
            nodes[o + VX] = (vx * (1 + n1 * loose * 1.6 + .10 * a * e.side) - a * .17) * s
            nodes[o + VY] = vy * (1 + n2 * loose - .03 * a * e.side) * s
            nodes[o + VZ] = vz * (1 + n1 * .4)
            nodes[o + RADIUS] = (if (isCore) .0165 else .0105) * mix(.72, 1.28, n3) *
                smooth(0.0, .02, fresh + .012 - .04 * hash(id, face.seed + 5)) * mix(.45, 1.1, clamp(p, 0.0, 1.0))
            nodes[o + BORN] = t
            nodes[o + STATE] = 1.0
        }
        for (k in 0 until if (isFirst) 5 else 2) if (dice.next() < .6 * p) {
            val q = .6 + .8 * dice.next()
            add(
                x, y, e.depth - .08, (vx * q + (dice.next() - .5) * (if (isFirst) 2.4 else 1.2)) * s, vy * (.6 + .8 * dice.next()) * s,
                vz * (.5 + dice.next()), .0022 + .0070 * dice.next().pow(3),
            )
        }
    }

    companion object {
        /** Нитей на глаз; точек в нити хватает на весь полёт. */
        const val STRANDS = 9
        const val NODES = 72
        const val STEP_S = 1.0 / 120

        /** После паузы камеры вода не догоняет всё пропущенное. */
        private const val LONGEST_S = .12

        /** Столько летят брызги пузыря, пока не упадут за кадр. */
        private const val SPRAY_S = .3

        /** Тяжесть, высот лица на секунду в квадрате. */
        const val G = 27.0
        private const val MAX_DROPS = 420

        const val NODE = 9
        const val VX = 3
        const val VY = 4
        const val VZ = 5
        const val RADIUS = 6
        const val BORN = 7
        const val STATE = 8

        // у капель место, скорость и радиус там же
        const val DROP = 10
        const val AGE = 7
        const val SEED = 8
        private const val DEAD = 9

        const val END = 3

        private const val EYE_LEFT = 33
        private const val EYE_RIGHT = 263

        /** Середина струи толще и держится дольше краёв. */
        fun isCore(strand: Int): Boolean = strand in 2..6
    }
}
