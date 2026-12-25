package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Камера, перед которой висит дым: ближе к ней — крупнее и дальше от середины кадра. Высоты — в высотах лица. */
internal object RageView {
    private const val CAMERA = 2.6

    fun scale(z: Double): Double = max(1 - z / CAMERA, .3)

    /** Место без перспективы: рисуем потом уже с ней. */
    fun flat(at: Double, whole: Int, z: Double): Double = whole / 2.0 + (at - whole / 2.0) * scale(z)

    fun seen(at: Double, whole: Int, z: Double): Double = whole / 2.0 + (at - whole / 2.0) / scale(z)
}

/** Откуда бьёт пар: два уха, потом две ноздри. */
internal class RageJets {

    /** По [STRIDE] чисел на струю. */
    val data = DoubleArray(COUNT * STRIDE)

    fun place(f: RageFace, width: Int, height: Int) {
        for (e in 0..1) {
            ear(f, e, width, height)
            nostril(f, e, width, height)
        }
    }

    private fun ear(f: RageFace, e: Int, width: Int, height: Int) {
        val s = if (e == 0) -1.0 else 1.0
        val i = if (e == 0) FaceMesh.EAR_LEFT else FaceMesh.EAR_RIGHT
        val other = if (e == 0) FaceMesh.EAR_RIGHT else FaceMesh.EAR_LEFT
        val size = f.size
        val across = f.across(i) + s * .035
        val down = f.down(i) - .015
        val toX = f.movedX(across, down)
        val toY = f.movedY(across, down)
        val margin = min(width, height) * .035
        val x = clamp(toX, margin, width - margin)
        if (abs(x - toX) / size > .01) {
            // ухо за краем кадра: пар всё равно валит сбоку
            put(e, size, x, toY + .10 * size, .14 * size, width, height, -s * f.axisX * .34, -.74, .10, power = .48, isBehind = true)
            return
        }
        // дальнее ухо спрятано за головой
        val far = smooth(.12, .40, (f.landmarks[i * 3 + 2] - f.landmarks[other * 3 + 2]) / size)
        val room = (if (s * f.axisX > 0) width - x else x) / size
        val lift = mix(1.75, .42, smooth(.12, .75, room))
        val lean = mix(.55, 1.0, smooth(.05, .4, room))
        val dx = s * f.axisX * lean
        val dy = -lift + s * f.axisY * lean
        val l = length(dx, dy, .1)
        put(e, size, x, toY, f.height(i) - (.02 + .24 * far) * size, width, height, dx / l, dy / l, .10 / l, power = 1.0, isBehind = far < .5)
    }

    private fun nostril(f: RageFace, e: Int, width: Int, height: Int) {
        val s = if (e == 0) -1.0 else 1.0
        val across = f.nostrils[e * 2]
        val down = f.nostrils[e * 2 + 1] - .008
        val k = 1.02 * s
        val dx = f.forwardX * .75 + f.axisX * k - f.axisY * .8
        val dy = f.forwardY * .4 + f.axisY * k + f.axisX * .85
        val l = length(dx, dy, FORWARD)
        put(
            2 + e, f.size, f.movedX(across, down), f.movedY(across, down), f.height(FaceMesh.NOSE_BASE) + .06 * f.size, width, height,
            dx / l, dy / l, FORWARD / l, power = 1.0, isBehind = true,
        )
    }

    private fun put(
        jet: Int, size: Double, x: Double, y: Double, z: Double, width: Int, height: Int, dx: Double, dy: Double, dz: Double, power: Double,
        isBehind: Boolean,
    ) {
        val o = jet * STRIDE
        data[o + X] = RageView.flat(x, width, z / size)
        data[o + Y] = RageView.flat(y, height, z / size)
        data[o + Z] = z
        data[o + DX] = dx
        data[o + DY] = dy
        data[o + DZ] = dz
        data[o + POWER] = power
        data[o + FLOOR] = if (isBehind) 1.0 else 0.0
    }

    companion object {
        const val COUNT = 4
        private const val FORWARD = .55

        const val X = 0
        const val Y = 1
        const val Z = 2
        const val DX = 3
        const val DY = 4
        const val DZ = 5
        const val POWER = 6

        /** Не ноль — клубам нельзя провалиться назад, за своё начало. */
        const val FLOOR = 7
        const val STRIDE = 8
    }
}
