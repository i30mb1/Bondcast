package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max

/**
 * Расчёт рыданий; рисует их [CryArt]. Перенесён из lab/faces/shader/cry.js и сверен с ним тестом; менять вид — сначала там. Память просит
 * один раз, на кадрах — ничего.
 */
internal class CryScene {

    private val dice = CryDice()
    val faces = Array(FACES) { CryFace(it, dice) }
    val light = FaceLight(FACES)
    val water = CryWater()
    val glass = CryGlass(dice)
    private val mood = CryMood()

    /** Кого рисовать, от дальних к близким, первые [count]. */
    val order: Array<CryFace> = faces.copyOf()
    var count = 0
        private set

    /** Самое близкое лицо: от него свет у всей воды, иначе он менялся бы на границе двух лиц. */
    val near: CryFace get() = order[count - 1]

    /** Есть что рисовать; нет — кадр камеры как есть. */
    var isPlaying = false
        private set

    /** Номер показа: от него зависят случайности. До первого лица — [NONE]. */
    var show = NONE
        private set

    private var width = 1
    private var height = 1

    /** Вырез для [boundFolds] и [boundFace]: x, y, ширина, высота, y вверх. */
    val cut = IntArray(4)
    private val slots = FaceSlots(faces) { light.forget(it.slot) }

    /** Лица и вода начнутся заново: их места и скорости — в точках старого кадра. Случайности остаются прежними. */
    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
        forget()
        glass.wipe()
    }

    fun restart() {
        show = NONE
        forget()
        glass.restart()
    }

    private fun forget() {
        for (f in faces) {
            f.forget()
            light.forget(f.slot)
        }
        water.clear()
        count = 0
        isPlaying = false
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра, как есть. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        val frame = clamp(dt, .001, .1)
        if (show == NONE && seen.isNotEmpty()) begin(pick(seen[0].mesh))
        slots.track(seen, t, max(dt, .001))
        for (f in faces) if (f.isUsed && !f.isSeen) f.tears.dry()
        sort()
        water.clear()
        isPlaying = count > 0 && t > 0 && t < CryTimeline.LENGTH_S
        if (!isPlaying) return
        mood.at(t)
        for (f in faces) if (f.isSeen) {
            f.advance(mood, frame, width, height)
            water.add(f, mood, width)
        }
        glass.advance(t, frame, order, count, width, height)
        glass.fill(water, t, mostShown(), width, height)
        light.fill(faces, width, height, frame)
    }

    private fun begin(show: Int) {
        this.show = show
        dice.start(show)
        for (f in faces) f.shuffle(show)
    }

    private fun mostShown(): Double {
        var share = 0.0
        for (i in 0 until count) share = max(share, order[i].shown)
        return share
    }

    private fun sort() {
        count = 0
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

    /** Случайное число показа — из того, где стоит первое лицо: так его повторит и образец. */
    private fun pick(mesh: FloatArray): Int = floor(hash(grain(mesh[FaceMesh.LIP_TOP * 3]), grain(mesh[FaceMesh.LIP_TOP * 3 + 1])) * 65536).toInt()

    private fun grain(x: Float): Int = floor(x * 64.0 + .5).toInt()

    // ---------- для шейдера

    /** Где на картинке такого размера играет лицо: складки кожи и само лицо, оно чуть больше. */
    fun boundFolds(f: CryFace, into: ArtSurface) = bound(f, 1.13, into)

    fun boundFace(f: CryFace, into: ArtSurface) = bound(f, 1.25, into)

    private fun bound(f: CryFace, reach: Double, into: ArtSurface) {
        val x = f.screenX(0.0, MIDDLE)
        val y = f.screenY(0.0, MIDDLE)
        val r = reach * f.size
        val kx = into.width.toDouble() / width
        val ky = into.height.toDouble() / height
        cut.cover((x - r) * kx, (y - r) * ky, (x + r) * kx, (y + r) * ky, into.width, into.height)
    }

    /** Остальные лица для [LiveShaders.OTHERS]: гаснущее уступает своё место. */
    fun fillOthers(f: CryFace, others: FloatArray) {
        others.fill(0f)
        var n = 0
        for (i in 0 until count) {
            val b = order[i]
            if (b !== f) others.put(b.screenX(0.0, MIDDLE), b.screenY(0.0, MIDDLE), b.size * b.shown, 1.0, at = n++ * 4)
        }
    }

    companion object {
        const val FACES = 4
        const val NONE = -1

        /** Середина головы, в высотах лица от рта. */
        private const val MIDDLE = -.22
    }
}
