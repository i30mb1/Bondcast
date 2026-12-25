package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/** Пузырь у рта: куда смотрит, какого размера и куда его увело. Форму по этим числам строит шейдер. */
internal class GumBall {

    /** Доля самого большого. */
    var full = 0.0
        private set

    /** Высота лица. */
    var size = 1.0
        private set
    var radius = 0.0
        private set

    // оси: поперёк лица, вниз и от лица; y вниз, z к зрителю
    val axisX = DoubleArray(3)
    val axisY = DoubleArray(3)
    val axisZ = DoubleArray(3)

    // середина губ
    var x = 0.0
        private set
    var y = 0.0
        private set

    /** Кольцо, которым он держится за губы. */
    var ring = 0.0
        private set
    var neck = 0.0
        private set

    /** Насколько провис, доля радиуса. */
    var sag = 0.0
        private set
    var lagX = 0.0
        private set
    var lagY = 0.0
        private set

    // каким его видно
    var centerX = 0.0
        private set
    var centerY = 0.0
        private set
    var seenRadius = 0.0
        private set

    fun measure(f: GumFace, t: Double) {
        full = if (GumTimeline.isLump(t)) GumTimeline.lump(t) else GumTimeline.ball(t)
        size = f.size
        radius = size * RADIUS * full
        // ось — нормаль лица, но чуть ниже: пузырь свисает
        set(axisZ, f.normalX * .92, f.normalY * .92 + .05 + .08 * full, max(-f.normalZ, .15))
        val k = f.axisX * axisZ[0] + f.axisY * axisZ[1]
        set(axisX, f.axisX - axisZ[0] * k, f.axisY - axisZ[1] * k, -axisZ[2] * k)
        axisY[0] = axisZ[1] * axisX[2] - axisZ[2] * axisX[1]
        axisY[1] = axisZ[2] * axisX[0] - axisZ[0] * axisX[2]
        axisY[2] = axisZ[0] * axisX[1] - axisZ[1] * axisX[0]
        x = f.screenX(0.0, f.seam)
        y = f.screenY(0.0, f.seam)
        ring = min(size * mix(.030, .052, smooth(0.0, .5, full)), radius * .72)
        neck = size * .012
        sag = .02 + .07 * full
        lagX = f.lag[0] * size * full
        lagY = f.lag[1] * size * full
        val near = 1 / max(1 - axisZ[2] * radius / (size * LENS), .3)
        centerX = x + (axisZ[0] * radius + lagX * .5) * near
        centerY = y + (axisZ[1] * radius + lagY * .5 + sag * radius * .4) * near
        seenRadius = radius * near
    }

    private fun set(axis: DoubleArray, x: Double, y: Double, z: Double) {
        val l = length(x, y, z)
        axis[0] = x / l
        axis[1] = y / l
        axis[2] = z / l
    }

    companion object {
        /** До зрителя, в высотах лица; то же число — в [GumBallShaders.SHAPE]. */
        const val LENS = 3.1

        /** Радиус самого большого, в высотах лица. */
        private const val RADIUS = .355

        /** Сетка шара для шейдера: углы от макушки и вокруг оси. Дальние от зрителя треугольники — первыми. */
        fun stream(rings: Int, sectors: Int): VertexStream {
            val stream = VertexStream((rings + 1) * (sectors + 1), 2)
            for (j in 0..rings) for (i in 0..sectors) {
                val o = stream.next()
                stream.data[o] = PI * (1 - j / rings.toDouble())
                stream.data[o + 1] = i / sectors.toDouble() * PI * 2
            }
            return stream
        }
    }
}
