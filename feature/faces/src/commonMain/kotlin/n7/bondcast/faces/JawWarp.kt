package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Рот открывает искажение кадра. Здесь оно же, но для точек лица: мерки губ и сами точки после него. Картинку так же двигает шейдер
 * с [SceneShaders.LIP_SHIFT] — числа обязаны совпадать. Длины — в высотах лица.
 */
internal class JawWarp(private val face: SlotFace) {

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

    // насколько зона расширяется под уголками
    var widenLeft = 0.0
        private set
    var widenRight = 0.0
        private set

    /** @param drop насколько опущена нижняя губа. @param lift насколько поднята верхняя. */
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
            if (q > 0) q += drop * lipShift(at, q, w, if (isRight) widenRight else widenLeft, .04, .42)
            else q -= lift * lipShift(at, -q, w, 1.0, .02, .15)
            moved[i * 2] = face.screenX(qx, line + q)
            moved[i * 2 + 1] = face.screenY(qx, line + q)
        }
    }

    /** Уголки рта мерим с каждой стороны отдельно, и насколько зона может расширяться под ними, не задев край лица. */
    private fun measure() {
        mouthLeft = max(-face.across(FaceMesh.MOUTH_LEFT), .02) * 1.03
        mouthRight = max(face.across(FaceMesh.MOUTH_RIGHT), .02) * 1.03
        cornerLeft = face.down(FaceMesh.MOUTH_LEFT)
        cornerRight = face.down(FaceMesh.MOUTH_RIGHT)
        seam = (face.down(FaceMesh.LIP_TOP) + face.down(FaceMesh.LIP_BOTTOM)) / 2
        var left = .3
        var right = .3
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
        widenLeft = clamp((left * .82 - mouthLeft) / EDGE_Y, .05, 1.15)
        widenRight = clamp((right * .82 - mouthRight) / EDGE_Y, .05, 1.15)
    }

    private companion object {
        /** Высота под ртом, на которой меряем ширину лица. */
        const val EDGE_Y = .05

        /** Какая доля раскрытия достаётся точке. */
        fun lipShift(x: Double, y: Double, w: Double, k: Double, a: Double, b: Double): Double {
            val g = x / (w + y * k)
            val e = max(0.0, 1 - g * g)
            return e * e * (3 - 2 * e) * (1 - smooth(a, b, y))
        }
    }
}
