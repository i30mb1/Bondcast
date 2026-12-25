package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Куда искажение лица уводит точки сетки. Шейдер [GumShaders.WARP] идёт от картинки к камере, здесь — обратный ход подбором. */
internal class GumWarp {

    private var width = 1.0
    private var height = 1.0
    private var outX = 0.0
    private var outY = 0.0

    fun resize(width: Int, height: Int) {
        this.width = width.toDouble()
        this.height = height.toDouble()
    }

    /** Наполняет точку [i] в [GumFace.points]. */
    fun place(f: GumFace, i: Int) {
        val toX = f.across(i)
        val toY = f.down(i)
        var x = toX
        var y = toY
        if (toX * toX + toY * toY < .6) for (n in 0 until TRIES) {
            toCamera(f, x, y, FaceMesh.LIP[i])
            val dx = toX - outX
            val dy = toY - outY
            x += dx * .62
            y += dy * .62
            if (abs(dx) + abs(dy) < 2e-5) break
        }
        f.points[i * 2] = f.screenX(x, y)
        f.points[i * 2 + 1] = f.screenY(x, y)
    }

    /** То же, что в шейдере. @param lip [FaceMesh.LIP]: у сомкнутых губ по знаку не понять, какая это. */
    private fun toCamera(f: GumFace, x: Double, y: Double, lip: Int) {
        val r2 = x * x + y * y
        outX = x
        outY = y
        if (r2 > .55) return
        val far = 1 - smooth(.35, .55, r2)
        pullCheek(f.puff, -f.left * 2.25)
        pullCheek(f.puff, f.right * 2.25)
        val s = 1 + .16 * f.suck * exp(-(outX * outX + outY * outY) / .055) * far
        outX *= s
        outY *= s
        val isRight = x >= 0
        val w = if (isRight) f.right else f.left
        purse(f, w)
        openMouth(f, w, if (isRight) f.rightDown else f.leftDown, lip)

        // у края кадра искажать нечего: за ним пусто
        val px = f.screenX(x, y)
        val py = f.screenY(x, y)
        val edge = smooth(0.0, .07, min(min(px, width - px), min(py, height - py)) / min(width, height))
        outX = mix(x, outX, edge)
        outY = mix(y, outY, edge)
    }

    private fun pullCheek(puff: Double, at: Double) {
        val dx = outX - at
        val dy = outY
        val k = clamp(.40 * puff * exp(-(dx * dx + dy * dy) / .0135), -.3, .45)
        outX -= dx * k
        outY -= dy * k
    }

    private fun purse(f: GumFace, w: Double) {
        val v = outY - f.seam
        val g = exp(-outX * outX / (w * w * 2.9) - v * v / .0062)
        outX *= 1 + .80 * f.purse * g * min(.72 + 2 * abs(v), .90)
        val part = min(abs(outX) / w, 1.0)
        outY = f.seam + v * (1 - .26 * f.purse * g + 1.1 * f.purse * g * part * part)
    }

    private fun openMouth(f: GumFace, w: Double, corner: Double, lip: Int) {
        val ax = abs(outX)
        val part = min(ax / w, 1.0)
        val raise = (corner - f.seam) * f.corners * part * part * (1 - smooth(w, w * 2.4, ax))
        val seam = mix(f.seam, corner, part * part) - raise
        val d = outY - seam
        val isUpper = if (lip == 0) d < 0 else lip == 1
        val away = max(if (isUpper) -d else d, 0.0)
        val m = max(1 - ax / w * (ax / w), 0.0)
        val open = f.jaw * if (f.jaw < 0) m * (2 - m) else m * (1.55 - .55 * m)
        val move = if (isUpper) .28 * open * (1 - smooth(.02, .16, away)) else .72 * open * (1 - smooth(.05, .30, away))
        outY = seam + (if (isUpper) -1 else 1) * (away - move) + raise * (1 - smooth(.02, .20, away))
    }

    private companion object {
        const val TRIES = 12
    }
}
