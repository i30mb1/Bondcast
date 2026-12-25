package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Числа о лицах для шейдеров; лица — подряд, только занятые места. */
internal class MidasUniforms {

    /** Середина и высота. */
    val origin = FloatArray(MidasScene.FACES * 4)

    /** Щёки и кожа между бровями на картинке, откуда берём цвет. */
    val cheeks = FloatArray(MidasScene.FACES * 4)
    val brows = FloatArray(MidasScene.FACES * 2)

    /** Два глаза на лицо: место, радиус и насколько глаз чужой. */
    val eyes = FloatArray(MidasScene.FACES * 8)

    /** Куда сдвинуть глаза, насколько увеличить и осветлить. */
    val gaze = FloatArray(MidasScene.FACES * 4)
    var count = 0
        private set

    /** Где золото и его свет: края в пикселях, y вниз, и тот же вырез для видеочипа. */
    val box = FloatArray(4)
    val cut = IntArray(4)

    /** Размытие от рывка головы, в долях кадра. */
    var smearX = 0.0
        private set
    var smearY = 0.0
        private set

    fun fill(faces: Array<MidasFace>, t: Double, sizes: MidasSizes) {
        count = 0
        smearX = 0.0
        smearY = 0.0
        eyes.fill(0f)
        for (f in faces) {
            if (!f.isUsed) continue
            if (count == 0 && !sizes.isLight) smear(f, sizes)
            put(origin, count * 4, f.centre[0], f.centre[1], f.size)
            for (j in 0..1) sample(cheeks, count * 4 + j * 2, f, FaceMesh.CHEEKS[j], sizes)
            sample(brows, count * 2, f, BETWEEN_BROWS, sizes)
            look(f, t)
            count++
        }
        if (count > 0) bound(faces, t, sizes)
    }

    private fun put(to: FloatArray, o: Int, x: Double, y: Double, z: Double) {
        to[o] = x.toFloat()
        to[o + 1] = y.toFloat()
        to[o + 2] = z.toFloat()
    }

    private fun sample(to: FloatArray, o: Int, f: MidasFace, point: Int, sizes: MidasSizes) {
        to[o] = (f.landmarks[point * 3] / sizes.width).toFloat()
        to[o + 1] = (1 - f.landmarks[point * 3 + 1] / sizes.height).toFloat()
    }

    private fun look(f: MidasFace, t: Double) {
        val alarm = MidasTimeline.alarm(t) * f.shown
        for (j in 0..1) {
            val iris = IRIS[j] * 3
            put(eyes, (count * 2 + j) * 4, f.landmarks[iris], f.landmarks[iris + 1], f.size * .12)
            eyes[(count * 2 + j) * 4 + 3] = alarm.toFloat()
        }
        val x = MidasTimeline.gazeX(t) * .044 * f.size
        val y = MidasTimeline.gazeY(t) * .024 * f.size
        put(gaze, count * 4, f.axisAcross[0] * x + f.axisDown[0] * y, f.axisAcross[1] * x + f.axisDown[1] * y, .12 * alarm)
        gaze[count * 4 + 3] = (1.6 * alarm).toFloat()
    }

    /** Медленную голову не мажем, быструю — чуть. */
    private fun smear(f: MidasFace, sizes: MidasSizes) {
        val way = length(f.driftX, f.driftY) * .02
        val k = smooth(.012, .03, way / f.size) * min(1.0, .012 * f.size / max(way, 1.0)) * .02
        smearX = f.driftX * k / sizes.width
        smearY = -f.driftY * k / sizes.height
    }

    private fun bound(faces: Array<MidasFace>, t: Double, sizes: MidasSizes) {
        var left = sizes.width.toDouble()
        var top = sizes.height.toDouble()
        var right = 0.0
        var bottom = 0.0
        for (f in faces) {
            if (!f.isUsed) continue
            left = min(left, f.centre[0] - f.size)
            right = max(right, f.centre[0] + f.size)
            top = min(top, f.centre[1] - f.size * .95)
            // струя льётся из-за верхнего края кадра
            if (t < MidasTimeline.CALM && f.shown > 0) top = min(top, -f.size * .2)
            bottom = if (f.drops.count > 0) sizes.height + f.size * .2 else max(bottom, f.centre[1] + f.size * 1.15)
        }
        box[0] = left.toFloat()
        box[1] = top.toFloat()
        box[2] = right.toFloat()
        box[3] = bottom.toFloat()
        cut[0] = floor(left).toInt().coerceIn(0, sizes.width)
        cut[1] = floor(sizes.height - bottom).toInt().coerceIn(0, sizes.height)
        cut[2] = max(0, ceil(right).toInt().coerceIn(0, sizes.width) - cut[0])
        cut[3] = max(0, ceil(sizes.height - top).toInt().coerceIn(0, sizes.height) - cut[1])
    }

    private companion object {
        const val BETWEEN_BROWS = 8

        /** Середины зрачков. */
        val IRIS = intArrayOf(468, 473)
    }
}
