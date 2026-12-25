package n7.bondcast.faces

import n7.bondcast.faces.TipsyTimeline.OUT
import n7.bondcast.faces.TipsyTimeline.SHRINK
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min

/** Числа одного хмельного лица; порядок в каждом описан в [TipsyShaders]. */
internal class TipsyUniforms {
    val quad = FloatArray(4)
    val head = FloatArray(4)
    val sway = FloatArray(4)
    val wide = FloatArray(4)
    val foam = FloatArray(4)
    val foamAge = FloatArray(3)
    val nose = FloatArray(4)
    val cheeks = FloatArray(8)
    val glow = FloatArray(3)
    val folds = FloatArray(8)

    /** Те же места, что в [TipsyScene.spots], но в точках картинки. */
    val spots = FloatArray(SPOTS * 2)

    fun fill(f: TipsyFace, t: Double, width: Int, height: Int) {
        val p = f.landmarks
        val x = p[FaceMesh.NOSE_BASE * 3]
        val y = p[FaceMesh.NOSE_BASE * 3 + 1]
        val far = 1.2 * f.size
        val high = 1.35 * f.size
        quad.put(max(x - far, 0.0), max(y - high, 0.0), min(x + far, width.toDouble()), min(y + high, height.toDouble()))
        head.put(x, y, f.sway.wide, f.sway.tall)
        sway.put(f.sway.x, f.sway.y, f.sway.roll, TipsyFlecks.NECK)
        wide.put(f.jaw.widenLeft, f.jaw.widenRight, f.foam.keep, f.foam.drop)
        val smear = clamp(log2(1 + f.sway.speed * f.size / 96 / 2), 0.0, 3.0)
        foam.put(f.foam.left, 1 / f.foam.width, smooth(.15, .4, t) * (1 - smooth(SHRINK, OUT, t)), smear)
        val mime = f.mime
        foamAge.put(mime.foamCome, mime.foamGone, f.foamSeed)
        nose.put(mix(f.across(4), f.across(2), .25), f.down(4) + .006, .92 * mime.flush, .72 * mime.flush)
        glow.put(mime.flush, mime.fold * if (f.smile == 1) .45 else 1.0, mime.fold * if (f.smile == 1) 1.0 else .45)
        for (i in 0..1) {
            val cheek = FaceMesh.CHEEKS[i]
            val apple = APPLES[i]
            val room = if (i == 0) f.across(cheek) - f.across(FaceMesh.EAR_LEFT) else f.across(FaceMesh.EAR_RIGHT) - f.across(cheek)
            cheeks.put(
                mix(f.across(cheek), f.across(apple), .45), mix(f.down(cheek), f.down(apple), .55), clamp(room * .62, .06, .135), .095, at = i * 4,
            )
            val s = if (i == 0) -1 else 1
            val wing = WINGS[i]
            val corner = CORNERS[i]
            folds.put(f.across(wing) + s * .012, f.down(wing), f.across(corner) + s * .030, f.down(corner) + .004, at = i * 4)
        }
        for (j in 0 until SPOTS) {
            spots[j * 2] = p[SKIN[j] * 3].toFloat()
            spots[j * 2 + 1] = p[SKIN[j] * 3 + 1].toFloat()
        }
    }

    private fun FloatArray.put(x: Double, y: Double, z: Double) {
        this[0] = x.toFloat()
        this[1] = y.toFloat()
        this[2] = z.toFloat()
    }

    companion object {
        const val SPOTS = 10

        /** Настоящая кожа вокруг каждого глаза: щека ближе к носу и к уху, нос, висок, лоб над бровью. */
        val SKIN = intArrayOf(100, 117, 122, 143, 104, 329, 346, 351, 372, 333)
        private val APPLES = intArrayOf(50, 280)

        /** Крылья носа. */
        private val WINGS = intArrayOf(129, 358)
        private val CORNERS = intArrayOf(61, 291)
    }
}
