package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Рот раскрыт во всю челюсть: в отличие от [JawWarp], вниз едет весь подбородок, а зона быстро расходится до краёв лица — иначе на скуле
 * была бы ступенька. Картинку так же двигает warp в [HoleShaders.PICTURE] — числа обязаны совпадать. Длины — в высотах лица.
 */
internal class HoleJaw(private val face: SlotFace) {

    /** Точки после искажения, x и y на экране. */
    val moved = Floats(FaceMesh.POINTS * 2)

    // от середины до уголков; высота уголков и линии рта
    var mouthLeft = 0.0
        private set
    var mouthRight = 0.0
        private set
    var cornerLeft = 0.0
        private set
    var cornerRight = 0.0
        private set
    var seam = 0.0
        private set

    // докуда расходится зона внизу
    var wideLeft = 0.0
        private set
    var wideRight = 0.0
        private set
    var chin = 0.0
        private set

    // середина раскрытого рта на экране
    val mouthX: Double get() = (moved[FaceMesh.LIP_TOP * 2] + moved[FaceMesh.LIP_BOTTOM * 2]) / 2
    val mouthY: Double get() = (moved[FaceMesh.LIP_TOP * 2 + 1] + moved[FaceMesh.LIP_BOTTOM * 2 + 1]) / 2

    /** @param drop насколько опущена нижняя губа. @param lift насколько поднята верхняя; меньше нуля — губы сжаты. */
    fun place(drop: Double, lift: Double) {
        measure()
        for (i in 0 until FaceMesh.POINTS) {
            val qx = face.across(i)
            val at = abs(qx)
            val isRight = qx >= 0
            val w = if (isRight) mouthRight else mouthLeft
            val t = min(at / w, 1.0)
            val line = mix(seam, if (isRight) cornerRight else cornerLeft, t * t)
            var q = face.down(i) - line
            // у закрытого рта губы на пиксель заходят друг за друга
            if (FaceMesh.LIP[i] == 1) q = min(q, -.0005)
            if (FaceMesh.LIP[i] == 2) q = max(q, .0005)
            if (q > 0) q += drop * jawShift(at, q, w, if (isRight) wideRight else wideLeft)
            else q -= lift * lipShift(at, -q, w)
            moved[i * 2] = face.screenX(qx, line + q)
            moved[i * 2 + 1] = face.screenY(qx, line + q)
        }
    }

    private fun measure() {
        mouthLeft = max(-face.across(FaceMesh.MOUTH_LEFT), .02) * 1.03
        mouthRight = max(face.across(FaceMesh.MOUTH_RIGHT), .02) * 1.03
        cornerLeft = face.down(FaceMesh.MOUTH_LEFT)
        cornerRight = face.down(FaceMesh.MOUTH_RIGHT)
        seam = (face.down(FaceMesh.LIP_TOP) + face.down(FaceMesh.LIP_BOTTOM)) / 2
        chin = max(face.down(FaceMesh.CHIN_TIP), .12)
        var left = .42
        var right = .42
        val oval = FaceMesh.OVAL
        for (i in oval.indices) {
            val a = oval[i]
            val b = oval[(i + 1) % oval.size]
            val ya = face.down(a) - EDGE_Y
            val yb = face.down(b) - EDGE_Y
            if (ya * yb > 0 || ya == yb) continue
            val at = mix(face.across(a), face.across(b), ya / (ya - yb))
            if (at < 0) left = -at else right = at
        }
        wideLeft = clamp(left * 1.6, mouthLeft + .02, .75)
        wideRight = clamp(right * 1.6, mouthRight + .02, .75)
    }

    /** Какая доля раскрытия достаётся точке под линией рта. */
    private fun jawShift(x: Double, y: Double, w: Double, wide: Double): Double {
        val g = x / (w + (wide - w) * y / (y + .11))
        val e = max(0.0, 1 - g * g)
        return e * e * 1.12 / (e + .12) * (1 - smooth(chin, chin + .36, y))
    }

    /** То же над ней. */
    private fun lipShift(x: Double, y: Double, w: Double): Double {
        val g = x / (w + y)
        val e = max(0.0, 1 - g * g)
        return e * e * (3 - 2 * e) * (1 - smooth(.02, .15, y))
    }

    private companion object {
        /** Высота под ртом, на которой меряем ширину лица. */
        const val EDGE_Y = .05
    }
}
