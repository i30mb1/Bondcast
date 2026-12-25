package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Расчёт злости: гримасы, пар, огонь и числа для видеочипа; рисует [RageArt]. Перенесён из lab/faces/shader/rage.js и сверен с ним тестом;
 * менять вид — сначала там. Память просит один раз, на кадрах — ничего.
 */
internal class RageScene(private val isLight: Boolean) {

    val faces = Array(FACES) { RageFace(it) }
    val mood = RageMood()
    val light = FaceLight(FACES)
    val uniforms = RageUniforms()

    /** Искры и копоть всех лиц. */
    val bits = VertexStream(RageBits.CAPACITY * FACES, 4, 4)

    /** Усталые кольца: по одному на лицо. */
    val rings = VertexStream(FACES, 4, 4, 4)

    /** Кого рисовать, от дальних к близким, первые [count]. */
    val order: Array<RageFace> = faces.copyOf()
    var count = 0
        private set

    /** Номер показа: от него зависят случайности. До первого лица — [NONE]. */
    var show = NONE
        private set

    /** Есть что рисовать: лица видно, показ идёт. */
    val isPlaying: Boolean get() = count > 0

    /** Высота самого близкого лица: по ней крупность завихрений воздуха. */
    val biggest: Double get() = if (count > 0) order[count - 1].size else 1.0

    /** Рты раскрыты, и в них видно зубы. */
    val hasTeeth: Boolean get() = count > 0 && mood.t < RageTimeline.CALM && order[0].mime.cave > .01

    /** Одному лицу — вся картинка зубов, нескольким — по четверти. */
    val teethPart: Double get() = if (count > 1) .5 else 1.0

    private val slots = FaceSlots(faces) { light.forget(it.slot) }
    private var width = 1
    private var height = 1

    /** Лица начнутся заново: их места и дым — в точках старого кадра. Случайности остаются прежними. */
    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
        forget()
    }

    fun restart() {
        show = NONE
        forget()
    }

    private fun forget() {
        for (f in faces) {
            f.forget()
            light.forget(f.slot)
        }
        count = 0
        bits.count = 0
        rings.count = 0
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра, как есть. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        if (show == NONE && seen.isNotEmpty()) {
            show = pick(seen[0].mesh)
            for (f in faces) f.shuffle(show)
        }
        slots.track(seen, t, max(dt, .001))
        count = 0
        if (t <= 0 || t >= RageTimeline.LENGTH_S) return
        sort()
        if (count == 0) return
        val frame = clamp(dt, .001, .1)
        mood.at(t)
        var amount = 0.0
        for (f in faces) if (f.isSeen) {
            play(f, t, frame)
            amount = max(amount, f.shown)
        }
        light.fill(faces, width, height, frame)
        uniforms.fill(mood, faces, amount, min(width, height))
        fillRings(t - RageTimeline.RING)
        bits.count = 0
        for (i in 0 until count) order[i].sparks.fill(bits, t, order[i].shown)
    }

    private fun play(f: RageFace, t: Double, dt: Double) {
        f.mime.act(f, mood)
        f.jets.place(f, width, height)
        val thin = THIN[count] * (if (isLight) .66 else 1.0)
        // чаще 50 раз в секунду дыму не нужно; без запаса число шагов скакало бы от последнего знака
        val n = max(1, ceil(dt * 50 - .001).toInt())
        for (i in 1..n) f.bursts.step(f, mood, t - dt + dt * i / n, dt / n, thin, width, height)
        f.smoke.fill(f, mood, width, height)
    }

    private fun sort() {
        for (f in faces) {
            if (!f.isSeen) continue
            var at = count++
            while (at > 0 && order[at - 1].size > f.size) {
                order[at] = order[at - 1]
                at--
            }
            order[at] = f
        }
    }

    /** @param age секунд, как кольцо вылетело. */
    private fun fillRings(age: Double) {
        rings.count = 0
        if (age <= 0 || age >= RING_S) return
        val d = rings.data
        val far = 1 - exp(-age * 2.2)
        val grown = 1 - exp(-age * 3.4)
        for (i in 0 until count) {
            val f = order[i]
            if (!f.bursts.hasRing) continue
            val o = rings.next()
            val s = f.size
            val seam = f.mime.seam
            d[o] = mix(f.screenX(0.0, seam), f.bursts.ringX, .5) + (f.forwardX * .25 + .03 * f.side) * s * far
            d[o + 1] = mix(f.screenY(0.0, seam), f.bursts.ringY, .5) + (.02 - .16 * far) * s
            d[o + 2] = s / RageView.scale(.05 + .5 * far)
            d[o + 3] = f.slot.toDouble()
            d[o + 4] = .022 + .118 * grown + .03 * age
            d[o + 5] = .016 + .024 * grown + .012 * age
            d[o + 6] = .45 + .25 * sin(age * 3 + f.seed)
            d[o + 7] = age * 7 + f.seed
            d[o + 8] = smooth(0.0, .05, age) * (1 - smooth(.62, 1.1, age)) * f.shown
            d[o + 9] = smooth(.35, 1.1, age) * 1.3
            d[o + 10] = 0.0
            d[o + 11] = 0.0
        }
    }

    /** Случайное число показа — из того, где стоит первое лицо: так его повторит и образец. */
    private fun pick(mesh: FloatArray): Int = 1 + floor(hash(grain(mesh[FaceMesh.LIP_TOP * 3]), grain(mesh[FaceMesh.LIP_TOP * 3 + 1])) * 256).toInt()

    private fun grain(x: Float): Int = floor(x * 64.0 + .5).toInt()

    companion object {
        const val FACES = 4
        const val NONE = -1

        /** Сколько живёт колечко. */
        private const val RING_S = 1.12

        /** Доля клубов на лицо, когда их столько: иначе телефон в дыму утонет. */
        private val THIN = doubleArrayOf(1.0, 1.0, .75, .6, .5)
    }
}
