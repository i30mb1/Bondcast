package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Числа одного лица с нарисованными глазами; порядок в каждом описан в [LiveShaders] и [EyeShaders]. */
internal class EyedUniforms {
    val mouth = FloatArray(4)
    val axis = FloatArray(4)
    val jaw = FloatArray(4)
    val wide = FloatArray(4)
    val cheek = FloatArray(4)
    val others = FloatArray(12)

    // по четыре на глаз
    val place = FloatArray(8)
    val real = FloatArray(8)
    val drawn = FloatArray(8)
    val lids = FloatArray(8)
    val look = FloatArray(8)
    val iris = FloatArray(8)
    val shake = FloatArray(8)

    fun fill(f: EyedFace, faces: Array<out EyedFace>, light: FaceLight) {
        val j = f.jaw
        mouth.put(f.x, f.y, f.size, j.seam)
        axis.put(f.axisX, f.axisY, j.mouthLeft, j.mouthRight)
        jaw.put(f.drop, f.lift, j.cornerLeft, j.cornerRight)
        wide.put(j.widenLeft, j.widenRight, 0.0, 0.0)
        light.cheeks.copyInto(cheek, 0, f.slot * 4, f.slot * 4 + 4)
        others.fill(0f)
        var n = 0
        for (b in faces) if (b !== f && b.isSeen) {
            others.put(b.landmarks[FaceMesh.NOSE_BASE * 3], b.landmarks[FaceMesh.NOSE_BASE * 3 + 1], b.size, b.shown, at = n++ * 4)
        }
        for (e in f.eyes) fill(e, f)
    }

    private fun fill(e: WetEye, f: EyedFace) {
        val o = e.index * 4
        val g = max(e.growth, 0.0)
        val q = 1 + e.wobble * .9
        place.put(e.x, e.y, e.axisX, e.axisY, at = o)
        real.put(e.width, e.up, e.down, f.halfGap, at = o)
        drawn.put(
            mix(e.width, e.radius * (1 - e.wobble * .5), g), mix(e.up, e.radius * f.kind.up * q, g), mix(e.down, e.radius * f.kind.down * q, g), g, at = o,
        )
        lids.put(e.upperLid, e.lowerLid, e.brow, if (e.hasBall) 1.0 else 0.0, at = o)
        val toX = clamp(e.lookX + e.slipX * 1.6, -.70, .70)
        val toY = clamp(e.lookY + e.slipY * 1.6, -.66, .66)
        val x = toX * e.axisX - toY * e.axisY
        val y = toX * e.axisY + toY * e.axisX
        val z = sqrt(max(1 - x * x - y * y, .05))
        val l = length(x, y, z)
        look.put(x / l, y / l, z / l, mix(clamp(e.iris / e.width, .3, .6), f.kind.iris, min(g, 1.0)), at = o)
        val smear = clamp(length(e.lookSpeedX, e.lookSpeedY) / 60 + max(length(e.headX, e.headY) - .4, 0.0) * .16, 0.0, 1.0)
        iris.put(e.pupil, e.seed, f.kind.vessels, smear, at = o)
        // за полвыдержки
        val k = f.size / 96
        shake.put(e.headX * k, e.headY * k, e.slipX * 3 + e.wobble * .8 + e.shiver, e.slipY * 3 + e.wobble * .8, at = o)
    }
}
