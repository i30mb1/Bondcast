package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Числа о лицах для [GumShaders.WARP] и [GumShaders.PICTURE]: видимые подряд, по четыре на каждое. */
internal class GumUniforms {

    var count = 0
        private set
    val origin = FloatArray(SIZE)
    val axis = FloatArray(SIZE)
    val jaw = FloatArray(SIZE)
    val bend = FloatArray(SIZE)
    val ball = FloatArray(SIZE)
    val oval = FloatArray(SIZE)

    /** Место лица: у [cheeks] и у карты света счёт по местам, а не подряд. */
    val slots = IntArray(GumScene.FACES)
    val cheeks = FloatArray(SIZE)

    /** Вне этого куска кадр не меняется: слева, снизу, ширина, высота. */
    val cut = IntArray(4)

    fun fill(faces: Array<GumFace>, t: Double, width: Int, height: Int) {
        fillCheeks(faces, width, height, cheeks)
        count = 0
        var left = width.toDouble()
        var top = height.toDouble()
        var right = 0.0
        var bottom = 0.0
        for (f in faces) {
            if (!f.isSeen) continue
            val o = count * 4
            val b = f.ball
            slots[count++] = f.slot
            put(origin, o, f.x, f.y, f.size, f.seam)
            put(axis, o, f.axisX, f.axisY, f.left, f.right)
            put(jaw, o, f.jaw, 0.0, f.leftDown, f.rightDown)
            put(bend, o, f.purse, f.puff, f.suck, f.corners)
            put(ball, o, b.centerX, b.centerY, b.seenRadius, f.shown * smooth(.05, .5, b.full) * GumTimeline.shadow(t))
            fillOval(f, o)
            val reach = max(f.size * .76, b.seenRadius * 1.9)
            left = min(left, f.x - reach)
            top = min(top, f.y - reach)
            right = max(right, f.x + reach)
            bottom = max(bottom, f.y + reach)
        }
        for (i in count * 4 until SIZE) ball[i] = 0f
        fillCut(floor(left).toInt(), floor(top).toInt(), ceil(right).toInt(), ceil(bottom).toInt(), width, height)
    }

    private fun fillOval(f: GumFace, o: Int) {
        var left = 9.0
        var top = 9.0
        var right = -9.0
        var bottom = -9.0
        for (i in FaceMesh.OVAL) {
            left = min(left, f.across(i))
            right = max(right, f.across(i))
            top = min(top, f.down(i))
            bottom = max(bottom, f.down(i))
        }
        val x = (left + right) / 2
        val y = (top + bottom) / 2
        put(oval, o, f.screenX(x, y), f.screenY(x, y), (right - left) / 2 * f.size, (bottom - top) / 2 * f.size)
    }

    private fun fillCut(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int) {
        cut[0] = left.coerceIn(0, width)
        cut[1] = height - bottom.coerceIn(0, height)
        cut[2] = max(0, right.coerceIn(0, width) - cut[0])
        cut[3] = max(0, bottom.coerceIn(0, height) - top.coerceIn(0, height))
    }

    private fun put(to: FloatArray, o: Int, x: Double, y: Double, z: Double, w: Double) {
        to[o] = x.toFloat()
        to[o + 1] = y.toFloat()
        to[o + 2] = z.toFloat()
        to[o + 3] = w.toFloat()
    }

    private companion object {
        const val SIZE = GumScene.FACES * 4
    }
}
