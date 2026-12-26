package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Клубы пара и огня вокруг одного лица. Летят в пространстве: x и y — точки кадра, z — к зрителю от ушей. */
internal class RagePuffs {

    /** Для видеочипа, от дальних к ближним: сначала [visible] клубов, потом четыре тёплых пятна над головой — они только греют воздух. */
    val stream = VertexStream(CAPACITY + RageJets.COUNT + WARM, 4, 4, 4, 4)

    /** Сколько первых записей [stream] — сам дым. */
    var visible = 0
        private set

    /** Сколько записей в [stream] всего. */
    var all = 0
        private set

    private val puffs = Floats(CAPACITY * STRIDE)
    private var count = 0
    private val order = IntArray(CAPACITY)

    /** Сколько света дошло до клуба через соседей. */
    private val light = Floats(CAPACITY)

    fun clear() {
        count = 0
        visible = 0
        all = 0
    }

    /** @param age сколько клуб уже успел пролететь: внутри шага они рождаются по очереди. @param floor ближе этого назад не падает. */
    fun add(
        f: RageFace, x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double, radius: Double, growth: Double, life: Double,
        isFire: Boolean, heat: Double, opacity: Double, age: Double, floor: Double = BOTTOMLESS,
    ) {
        if (count >= CAPACITY) return
        val o = count++ * STRIDE
        puffs[o + X] = x + vx * age
        puffs[o + Y] = y + vy * age
        puffs[o + Z] = z + vz * age
        puffs[o + VX] = vx
        puffs[o + VY] = vy
        puffs[o + VZ] = vz
        puffs[o + RADIUS] = radius
        puffs[o + GROWTH] = growth
        puffs[o + AGE] = age
        puffs[o + LIFE] = life
        puffs[o + ANGLE] = f.random() * TURN
        puffs[o + SPIN] = f.spread(2.2)
        puffs[o + SHAPE] = floor(f.random() * SHAPES)
        puffs[o + IS_FIRE] = if (isFire) 1.0 else 0.0
        puffs[o + SEED] = f.random()
        puffs[o + HEAT] = heat
        puffs[o + OPACITY] = opacity
        puffs[o + MIRROR] = if (f.random() < .5) -1.0 else 1.0
        puffs[o + FLOOR] = floor
    }

    fun move(f: RageFace, t: Double, dt: Double, air: RageAir) {
        val s = f.size
        var kept = 0
        for (i in 0 until count) {
            val o = i * STRIDE
            puffs[o + AGE] += dt
            val age = puffs[o + AGE] / puffs[o + LIFE]
            if (age >= 1) continue
            val isSteam = puffs[o + IS_FIRE] == 0.0
            val radius = puffs[o + RADIUS]
            val speed = length(puffs[o + VX], puffs[o + VY], puffs[o + VZ])
            air.at(puffs[o + X] / s, puffs[o + Y] / s, puffs[o + Z] / s, t)
            val drag = exp(-dt * (if (isSteam) 4.3 else 3.6))
            val curl = min(radius / (.09 * s), 1.0) * s * (if (isSteam) 2.3 else 2.1) * dt
            val rise = -(if (isSteam) .85 else .45) * s * dt * min(radius / (.06 * s), 1.0) * 2.2
            puffs[o + VX] = puffs[o + VX] * drag + air.x * curl
            puffs[o + VY] = puffs[o + VY] * drag + air.y * curl + rise
            puffs[o + VZ] = puffs[o + VZ] * drag + air.z * curl * .6
            // свежий клуб ещё едет вместе с головой
            val near = (1 - age).let { it * it * it * it } * .9
            puffs[o + X] += (puffs[o + VX] + f.speedX * near) * dt
            puffs[o + Y] += (puffs[o + VY] + f.speedY * near) * dt
            puffs[o + Z] = min(puffs[o + Z] + puffs[o + VZ] * dt, s * 1.45)
            puffs[o + RADIUS] = min(radius + (speed * puffs[o + GROWTH] + .07 * s) * dt, s * .34)
            puffs[o + ANGLE] += puffs[o + SPIN] * dt * (1 + speed / s * .6)
            puffs[o + Z] = max(puffs[o + Z], puffs[o + FLOOR] + puffs[o + RADIUS] * .7)
            if (kept != i) puffs.raw.copyInto(puffs.raw, kept * STRIDE, o, o + STRIDE)
            kept++
        }
        count = kept
    }

    fun fill(f: RageFace, mood: RageMood, width: Int, height: Int) {
        sort()
        darken()
        stream.count = 0
        val eyesX = (f.eyeX[0] + f.eyeX[1]) / 2
        val eyesY = (f.eyeY[0] + f.eyeY[1]) / 2 - .03
        val lookX = f.screenX(eyesX, eyesY)
        val lookY = f.screenY(eyesX, eyesY)
        for (k in 0 until count) puff(order[k], f, lookX, lookY, width, height)
        if (mood.hasSteam && mood.steam > .05) for (jet in 0 until RageJets.COUNT) root(jet, f, mood, width, height)
        visible = stream.count
        if (mood.warmth * f.shown > 0) for (i in 0 until WARM) warm(i, f, mood.warmth * f.shown)
        all = stream.count
    }

    /** От дальних к ближним, равные — как родились. */
    private fun sort() {
        for (i in 0 until count) {
            val z = puffs[i * STRIDE + Z]
            var at = i
            while (at > 0 && puffs[order[at - 1] * STRIDE + Z] > z) {
                order[at] = order[at - 1]
                at--
            }
            order[at] = i
        }
    }

    /** Соседи со стороны лампы заслоняют свет. */
    private fun darken() {
        for (i in 0 until count) {
            val o = i * STRIDE
            val x0 = puffs[o + X]
            val y0 = puffs[o + Y]
            val z0 = puffs[o + Z]
            var dark = 0.0
            for (j in 0 until count) {
                if (j == i) continue
                val q = j * STRIDE
                val x = puffs[q + X] - x0
                val y = puffs[q + Y] - y0
                val z = puffs[q + Z] - z0
                val along = x * LAMP[0] + y * LAMP[1] + z * LAMP[2]
                if (along < 0) continue
                val r = puffs[q + RADIUS]
                val aside = x * x + y * y + z * z - along * along
                if (aside < r * r) {
                    dark += (1 - aside / (r * r)) * puffs[q + OPACITY] * min(along / r, 1.0) * (1 - puffs[q + AGE] / puffs[q + LIFE])
                }
            }
            light[i] = .16 + .84 * exp(-dark * .42)
        }
    }

    private fun puff(i: Int, f: RageFace, lookX: Double, lookY: Double, width: Int, height: Int) {
        val o = i * STRIDE
        val s = f.size
        val isSteam = puffs[o + IS_FIRE] == 0.0
        val age = puffs[o + AGE]
        val u = age / puffs[o + LIFE]
        val z = puffs[o + Z] / s
        val radius = min(puffs[o + RADIUS] * 1.68 / RageView.scale(z), min(width, height) * .52)
        val x = RageView.seen(puffs[o + X], width, z)
        val y = RageView.seen(puffs[o + Y], height, z)
        if (x + radius < 0 || x - radius > width || y + radius < 0 || y - radius > height) return
        val cos = cos(puffs[o + ANGLE]) * radius
        val sin = sin(puffs[o + ANGLE]) * radius
        val ax = cos * puffs[o + MIRROR]
        val ay = sin * puffs[o + MIRROR]
        val vx = puffs[o + VX]
        val vy = puffs[o + VY]
        val speed = length(vx, vy).orOne()
        // вытянут вдоль полёта
        val longer = min(speed * .022 / radius, 1.9)
        val ex = vx / speed
        val ey = vy / speed
        val la = (ax * ex + ay * ey) * longer
        val lb = (sin * ex - cos * ey) * longer
        val near = clamp(puffs[o + RADIUS] / (.05 * s), 0.0, 1.0)
        var opacity = puffs[o + OPACITY] *
            (if (isSteam) mix(1.0, .60, near) * (1 - u).pow(1.15) else smooth(0.0, .05, u) * (1 - smooth(.35, 1.0, u)) * .90) *
            (1 - .75 * smooth(.95, 1.45, z)) * f.shown
        // злые глаза всегда видно
        if (z > .05) {
            val dx = (x - lookX) / s
            val dy = (y - lookY) / s
            val big = radius / s
            opacity *= 1 - (if (isSteam) .72 else .85) * exp(-(dx * dx / (.09 + big * big * .5) + dy * dy / (.022 + big * big * .35)))
        }
        val heat = if (isSteam) 0.0 else puffs[o + HEAT] * (1 - smooth(.26, .80, u)) * (1 + .15 * sin(age * 40 + puffs[o + SEED] * 9))
        put(
            x, y, z, opacity, ax + ex * la, ay + ey * la, sin + ex * lb, -cos + ey * lb, clamp(u * 1.1, 0.0, 1.0), puffs[o + SHAPE], light[i],
            heat, if (isSteam) .96 else .13 + .10 * u, puffs[o + SEED], mix(.15, 1.1, u),
        )
    }

    /** Корень струи: он на месте всегда, как бы быстро ни улетали клубы. */
    private fun root(jet: Int, f: RageFace, mood: RageMood, width: Int, height: Int) {
        val o = jet * RageJets.STRIDE
        val jets = f.jets.data
        val s = f.size
        val isEar = jet < 2
        val long = (if (isEar) .085 else .060) * s * (.8 + .4 * hash(floor(mood.t * 97).toInt(), jet))
        val wide = (if (isEar) .040 else .026) * s
        val l = length(jets[o + RageJets.DX], jets[o + RageJets.DY]).orOne()
        val x = jets[o + RageJets.DX] / l
        val y = jets[o + RageJets.DY] / l
        val z = jets[o + RageJets.Z] / s
        put(
            RageView.seen(jets[o + RageJets.X] + x * long * .55, width, z), RageView.seen(jets[o + RageJets.Y] + y * long * .55, height, z),
            z + .02, smooth(.35, .85, mood.steam) * .95 * f.shown, x * long, y * long, -y * wide, x * wide,
            .1, ((floor(mood.t * 24 + .5).toInt() + jet) % SHAPES).toDouble(), .9, 0.0, .96, hash(floor(mood.t * 53).toInt(), jet), .2,
        )
    }

    private fun warm(i: Int, f: RageFace, power: Double) {
        val s = f.size
        val x = f.screenX(f.middleX, -.80) + (if (i % 2 == 0) -.2 else .2) * s
        val y = f.screenY(f.middleX, -.80) - (i / 2) * .28 * s
        put(x, y, -3.0, .55 * power, s * .42, 0.0, 0.0, s * .42, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    }

    private fun put(
        x: Double, y: Double, z: Double, opacity: Double, ax: Double, ay: Double, bx: Double, by: Double, age: Double, shape: Double,
        light: Double, heat: Double, white: Double, seed: Double, torn: Double,
    ) {
        val d = stream.data
        val o = stream.next()
        d[o] = x
        d[o + 1] = y
        d[o + 2] = z
        d[o + 3] = opacity
        d[o + 4] = ax
        d[o + 5] = ay
        d[o + 6] = bx
        d[o + 7] = by
        d[o + 8] = age
        d[o + 9] = shape
        d[o + 10] = light
        d[o + 11] = heat
        d[o + 12] = white
        d[o + 13] = seed
        d[o + 14] = torn
        d[o + 15] = 0.0
    }

    companion object {
        /** На лицо. */
        const val CAPACITY = 340
        const val BOTTOMLESS = -1e9

        /** Примерно откуда светит лампа, для теней между клубами и на стене. Сами клубы шейдер освещает уже измеренной. */
        val LAMP = length(.22, .62, .72).let { doubleArrayOf(.22 / it, -.62 / it, .72 / it) }

        /** Тёплых пятен над головой. */
        private const val WARM = 4

        /** Облачек в готовой картинке. */
        private const val SHAPES = 4
        private const val TURN = 6.2832

        private const val X = 0
        private const val Y = 1
        private const val Z = 2
        private const val VX = 3
        private const val VY = 4
        private const val VZ = 5
        private const val RADIUS = 6
        private const val GROWTH = 7
        private const val AGE = 8
        private const val LIFE = 9
        private const val ANGLE = 10
        private const val SPIN = 11
        private const val SHAPE = 12
        private const val IS_FIRE = 13
        private const val SEED = 14
        private const val HEAT = 15
        private const val OPACITY = 16

        /** ±1: облачко и его отражение. */
        private const val MIRROR = 17
        private const val FLOOR = 18
        private const val STRIDE = 19
    }
}
