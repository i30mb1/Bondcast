package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Размеры промежуточных картинок. */
internal class HoleSizes(val width: Int, val height: Int, isLight: Boolean) {
    private val rough = if (isLight) 6 else 4

    /** Голова и свет на ней. */
    val headWidth = max(1, (width / rough.toDouble()).roundToInt())
    val headHeight = max(1, (height / rough.toDouble()).roundToInt())
    val mouthWidth = max(1, (width / 2.0).roundToInt())
    val mouthHeight = max(1, (height / 2.0).roundToInt())
    val room = RoomSize(width, height)
}

/**
 * Расчёт чёрной дыры: чьё лицо её глотает, где она и что с лицом; числа для видеочипа. Видеочипа не касается, поэтому один на обе платформы.
 * Перенесён из lab/faces/shader/hole.js и сверен с ним тестом; менять вид — сначала там.
 *
 * Глотает одно лицо, самое крупное в начале. Пропало — эффект за треть секунды гаснет, вернулось — проявляется; другое лицо в кадре его
 * подменит. Память просит один раз, на кадрах — ничего.
 */
internal class HoleScene(private val isLight: Boolean) {

    val faces = Array(FACES) { HoleFace(it) }
    val path = HolePath()
    val sparks = HoleSparks()
    val uniforms = HoleUniforms()
    val lips = LipRing(LIP_SOFT)

    /** Раскрытый рот: x, y, раскрытие, темнота. */
    val mouth = VertexStream(LipRing.THROAT, 2, 2)

    var sizes = HoleSizes(1, 1, isLight)
        private set

    /** Кто глотает; null — никого нет. */
    var main: HoleFace? = null
        private set

    /** Насколько виден эффект: 0 — кадр как есть. */
    val amount: Double get() = main?.let { it.shown * share } ?: 0.0

    /** Дыра ещё не проглочена. */
    var isOut = true
        private set

    /** Сила пламени; для [HoleShaders.HOLE]. */
    var fire = 0.0
        private set

    /** Тени от носа и бровей: у самого рта почти сходят. */
    var shade = 1.0
        private set

    private var share = 1.0
    private val slots = FaceSlots(faces) { if (it === main) main = null }

    fun resize(width: Int, height: Int) {
        sizes = HoleSizes(width, height, isLight)
        restart()
    }

    fun restart() {
        faces.forEach { it.forget() }
        main = null
        share = 1.0
        path.restart()
        sparks.restart(0.0)
        mouth.count = 0
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        slots.track(seen, t, max(dt, .001))
        choose(t, dt)
        val f = main
        mouth.count = 0
        if (f == null) {
            sparks.build(t, 0.0)
            return
        }
        isOut = t < HoleTimeline.SHUT
        val gap = f.gap
        // открытому рту помогать почти не надо, но на паузу его придётся закрыть
        val open = JAW * HoleTimeline.jaw(t) * mix(1.0, .30, smooth(.015, .10, gap))
        val shut = gap / 2 * .96 * HoleTimeline.pursed(t)
        for (g in faces) {
            if (!g.isUsed) continue
            if (g === f) g.jaw.place(open - shut, open * .28 - shut) else g.jaw.place(0.0, 0.0)
            g.normals.measure(g.landmarks)
        }
        val frame = clamp(dt, .001, .1)
        path.follow(f, t, frame, sizes.width, sizes.height)
        sparks.step(path, f.jaw.mouthX, f.jaw.mouthY, f.size, t, frame)
        sparks.build(t, amount)
        buildMouth(f, t)
        fillFace(f, open - shut, open * .28 - shut, gap)
        fillCheeks(f, t)
        fillHole(f, t)
        fillBurp(f, t)
    }

    /** Самое крупное; потом то же самое, пока оно есть. */
    private fun choose(t: Double, dt: Double) {
        val old = main
        if (old != null && (old.shown > 0 || !hasSeen())) {
            share = min(1.0, share + dt / FADE_S)
            return
        }
        var best: HoleFace? = null
        for (f in faces) if (f.isUsed && f.lost == 0.0 && f.size > (best?.size ?: 0.0)) best = f
        main = best ?: return
        // посреди показа — плавно
        share = if (t > SUDDEN_S) 0.0 else 1.0
        path.restart()
        sparks.restart(t)
    }

    private fun hasSeen(): Boolean {
        for (f in faces) if (f.isUsed && f.lost == 0.0) return true
        return false
    }

    private fun buildMouth(f: HoleFace, t: Double) {
        val open = clamp(HoleTimeline.jaw(t) * 2.6, 0.0, 1.0)
        if (open < .02) return
        lips.build(f.jaw.moved, open)
        lips.throat(f.jaw.mouthX, f.jaw.mouthY, open, open * .5) { x, y, hole, deep ->
            mouth.data.raw.put(x, y, hole, deep, mouth.next())
        }
    }

    // ---------- числа для видеочипа

    private fun fillFace(f: HoleFace, drop: Double, lift: Double, gap: Double) {
        val j = f.jaw
        uniforms.mouth.put(f.x, f.y, f.size, j.seam)
        uniforms.axis.put(f.axisX, f.axisY, j.mouthLeft, j.mouthRight)
        uniforms.jaw.put(drop, lift, j.cornerLeft, j.cornerRight)
        uniforms.wide.put(j.wideLeft, j.wideRight, j.chin, gap / 2)
        uniforms.lips.put(j.mouthX, j.mouthY, max((j.mouthLeft + j.mouthRight) / 2, .04) * f.size, 0.0)
        uniforms.head[0] = f.headX.toFloat()
        uniforms.head[1] = path.side.toFloat()
        for (i in 0..1) {
            val eye = EYES[i]
            val radius = abs(f.landmarks[eye[1] * 3] - f.landmarks[eye[2] * 3]) / 2 + 1
            val lids = abs(f.landmarks[eye[3] * 3 + 1] - f.landmarks[eye[4] * 3 + 1])
            uniforms.eyes.put(f.landmarks[eye[0] * 3], f.landmarks[eye[0] * 3 + 1], radius, smooth(.45, 1.0, lids / radius), i * 4)
        }
    }

    private fun fillCheeks(f: HoleFace, t: Double) {
        val puff = HoleTimeline.puffed(t)
        val roll = HoleTimeline.roll(t)
        val lean = roll * .38 * HoleTimeline.rolling(t)
        for (i in 0..1) {
            var x = 0.0
            var y = 0.0
            for (k in CHEEKS[i]) {
                x += f.landmarks[k * 3] / 3
                y += f.landmarks[k * 3 + 1] / 3
            }
            uniforms.cheeks.put(x, y, f.size * .155, .50 * puff * (1 + (if (i == 1) 1 else -1) * lean), i * 4)
        }
        uniforms.puff.put(clamp(puff, 0.0, 1.2) * (.72 + .28 * sin(t * 19)), HoleTimeline.stare(t), 0.0, t)
        val at = .5 + .5 * roll
        val c = uniforms.cheeks
        uniforms.ball.put(
            mix(c[0].toDouble(), c[4].toDouble(), at),
            mix(c[1].toDouble(), c[5].toDouble(), at) + sin(PI * at) * f.size * .03,
            .17,
            0.0,
        )
    }

    private fun fillHole(f: HoleFace, t: Double) {
        val s = f.size
        val m = path.mass
        val x = f.jaw.mouthX
        val y = f.jaw.mouthY
        val eaten = HoleTimeline.swallow(t)
        val born = HoleTimeline.birth(t)
        val near = HoleTimeline.near(t)
        val alive = if (isOut) 1.0 else 0.0
        val on = smooth(HoleTimeline.BITE - .04, HoleTimeline.BITE + .16, t) * alive

        var ax = path.x - x
        var ay = path.y - y
        val way = length(ax, ay).orOne()
        ax /= way
        ay /= way
        val radius = 14 * m / way
        val squeeze = mix(1.0, clamp(radius * .62, .09, .30), smooth(0.0, .40, eaten))
        val at = mix(1.0, -radius, smooth(.12, 1.02, eaten).pow(1.45))
        uniforms.tube.put(ax, ay, way, .10 * path.side * (if (ax * path.side > 0) 1 else -1))
        uniforms.along.put(at, squeeze, on, max(f.jaw.mouthLeft + f.jaw.mouthRight, .05) * .34 * s / (12 * m))

        fire = HoleTimeline.ignite(t)
        val power = fire * HoleTimeline.flicker(t) * (.10 + .90 * near) * smooth(0.0, .35, m / (s * .04)) * alive * (1 - .55 * smooth(.6, 1.0, eaten))
        val lens = min(12.5 * m * (1 + .45 * (1 - near)), max(6.5 * m, .9 * path.space)) * born * (1 - smooth(.0, .75, eaten)) * alive
        uniforms.hole.put(if (isOut) path.x else x, if (isOut) path.y else y, max(m * mix(.05, 1.0, born), .5), max(lens, .01))
        uniforms.pull.put(
            1.5 * smooth(.5, 2.8, t) * (1 - smooth(.5, 1.0, eaten)) * alive * path.side,
            if (isOut) power else .8 * HoleTimeline.flash(t),
            max(path.tight, smooth(1.35, 1.75, t)),
            .84 * smooth(.1, 1.3, t) * (1 - smooth(.75, 1.0, eaten)) * alive,
        )

        // свет идёт оттуда, где дыру видно; после глотка — изо рта
        val seen = clamp(at, 0.0, 1.0)
        uniforms.lamp[0] = (if (isOut) mix(path.x, x + ax * way * seen, on) else x).toFloat()
        uniforms.lamp[1] = (if (isOut) mix(path.y, y + ay * way * seen, on) else y + s * .02).toFloat()
        uniforms.lamp[2] = (if (isOut) s * mix(-.2, .46, smooth(1.0, 2.7, t)) + s * .25 * on else s * .72).toFloat()
        shade = 1 - .75 * on
        val roll = -.36 * path.side + .10 * sin(t * 1.3)
        val rise = .27 + .05 * sin(t * 1.7)
        uniforms.pose.put(cos(roll), sin(roll), cos(rise), sin(rise))
    }

    private fun fillBurp(f: HoleFace, t: Double) {
        val x = f.jaw.mouthX
        val y = f.jaw.mouthY
        val w = sizes.width.toDouble()
        val h = sizes.height.toDouble()
        val eaten = HoleTimeline.swallow(t)
        val b = HoleTimeline.wave(t)
        val isBefore = t < HoleTimeline.BURP
        val corner = max(max(length(x, y), length(w - x, y)), max(length(x, h - y), length(w - x, h - y)))
        val force = if (isBefore || b >= 1) 0.0 else min(w, h) * .040 * smooth(.02, .22, b) * (1 - smooth(.55, 1.0, b))
        uniforms.wave.put(x, y, if (isBefore) -999.0 else corner * 1.12 * (1 - (1 - b).pow(1.7)), force)
        val alive = if (isOut) 1.0 else 0.0
        val burp = HoleTimeline.BURP
        uniforms.look.put(
            if (isBefore) 1.0 else 1 - smooth(0.0, .35, b),
            1.15 * smooth(.15, .6, eaten) * alive + .6 * bump(t, burp - .03, burp + .04, burp + .08, burp + .34),
            .55 * smooth(.7, 1.0, eaten) * (1 - smooth(.45, .9, b)),
            alive,
        )
    }

    companion object {
        const val FACES = 4

        /** Насколько опускается нижняя губа, в высотах лица. */
        const val JAW = .094
        private const val LIP_SOFT = 2.5
        private const val FADE_S = .3

        /** До этого эффекта ещё не видно. */
        private const val SUDDEN_S = .1

        /** Где надуваются щёки. */
        private val CHEEKS = arrayOf(intArrayOf(205, 207, 187), intArrayOf(425, 427, 411))

        /** Зрачок, его бока, веки. */
        private val EYES = arrayOf(intArrayOf(468, 469, 471, 159, 145), intArrayOf(473, 474, 476, 386, 374))
    }
}
