package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max

/**
 * Расчёт вида с нарисованными глазами: места лиц, случайности показа, свет, цвет радужек, рот. Видеочипа не касается. Память просит один раз,
 * на кадрах — ничего.
 */
internal abstract class EyedScene<F : EyedFace>(val faces: Array<F>) {

    val light = FaceLight(faces.size)
    val mouth = MouthMask(faces.size)
    val uniforms = EyedUniforms()

    /** Глаза, чей настоящий цвет ещё собираем: место, радиус, доля нового. Остальные — нули. */
    val irisAt = FloatArray(faces.size * 8)
    var needsIris = false
        private set

    /** Кого рисовать, от дальних к близким, первые [count]. */
    val order: Array<F> = faces.copyOf()
    var count = 0
        private set

    /** Номер показа: от него зависят случайности. До первого лица — [NONE]. */
    var show = NONE
        private set

    var width = 1
        private set
    var height = 1
        private set
    private val slots = FaceSlots(faces) { light.forget(it.slot) }

    /** Лица начнутся заново: их места и скорости — в точках старого кадра. Случайности остаются прежними. */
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
        mouth.clear()
        count = 0
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        val frame = clamp(dt, .001, .1)
        slots.track(seen, t, max(dt, .001))
        if (show == NONE && seen.isNotEmpty()) {
            show = pick(seen[0].mesh)
            for (f in faces) f.shuffle(show * 97 + f.slot * 7919)
        }
        mouth.clear()
        for (f in faces) if (f.isSeen) {
            f.advance(t, frame, width, height)
            f.jaw.place(f.drop, f.lift)
            mouth.add(f.jaw.moved, f.mouthOpen)
        }
        light.fill(faces, width, height, frame)
        fillIris(t)
        sort()
    }

    /** Числа одного лица — в [uniforms]. */
    fun fill(f: F) = uniforms.fill(f, faces, light)

    private fun fillIris(t: Double) {
        needsIris = false
        irisAt.fill(0f)
        for (f in faces) {
            if (!f.isSeen || f.lost > 0 || f.irisFrames > 0 && t >= IRIS_S) continue
            needsIris = true
            f.irisFrames++
            for (e in f.eyes) {
                val o = WetEye.IRIS[e.index] * 3
                // прикрытый глаз своего цвета почти не показывает
                val share = if (f.irisFrames == 1) 1.0 else smooth(.02, .05, e.up + e.down) / f.irisFrames
                irisAt.put(f.landmarks[o], f.landmarks[o + 1], e.iris * f.size, share, at = (f.slot * 2 + e.index) * 4)
            }
        }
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

    companion object {
        const val FACES = 4
        const val NONE = -1

        /** Сколько собираем цвет радужки: потом настоящий глаз уже закрыт. */
        private const val IRIS_S = .05
    }
}
