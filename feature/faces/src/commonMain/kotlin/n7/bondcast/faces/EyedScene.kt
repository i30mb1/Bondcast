package n7.bondcast.faces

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
    val order: Array<F> get() = queue.faces
    val count: Int get() = queue.count
    private val queue = FaceQueue(faces)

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
        queue.clear()
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        val frame = clamp(dt, .001, .1)
        slots.track(seen, t, max(dt, .001))
        if (show == NONE && seen.isNotEmpty()) {
            show = pickShow(seen[0].mesh)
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
        queue.sort()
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

    companion object {
        const val FACES = 4
        const val NONE = -1

        /** Сколько собираем цвет радужки: потом настоящий глаз уже закрыт. */
        private const val IRIS_S = .05
    }
}
