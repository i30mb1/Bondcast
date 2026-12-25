package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Пенные усы: где лежат. Рисует их шейдер лица. Длины — в высотах лица. */
internal class TipsyFoam(private val face: TipsyFace) {

    /** От левого конца до правого ровными шагами: нижний край и толщина. */
    val line = Floats(COUNT * 2)
    var left = 0.0
        private set
    var width = 1.0
        private set

    /** Насколько пена не слушает кисти и на сколько при этом съехала вниз вместе с губой. */
    var keep = 0.0
        private set
    var drop = 0.0
        private set
    private val lipX = DoubleArray(LIP.size)
    private val lipY = DoubleArray(LIP.size)

    /** По краю верхней губы. */
    fun measure() {
        val last = LIP.size - 1
        for (i in 0..last) {
            lipX[i] = face.across(LIP[i])
            lipY[i] = face.down(LIP[i])
            if (i > 0) lipX[i] = max(lipX[i], lipX[i - 1] + .002)
        }
        val middle = face.down(LIP[last / 2])
        val thick = clamp((middle + .018 - face.down(FaceMesh.NOSE_BASE)) * .92, .042, .092)
        left = lipX[0] - clamp((lipX[0] - face.across(FaceMesh.EAR_LEFT)) * .30, .014, .040)
        val right = lipX[last] + clamp((face.across(FaceMesh.EAR_RIGHT) - lipX[last]) * .30, .014, .040)
        width = right - left
        val center = face.across(LIP[last / 2])
        for (i in 0 until COUNT) {
            val x = mix(left, right, i / (COUNT - 1.0))
            val s = clamp((x - center) / ((if (x < center) left else right) - center), 0.0, 1.0)
            line[i * 2] = lipAt(x) + mix(.019, -.012, s * s)
            line[i * 2 + 1] = thick * (1 + .22 * sin(PI * min(s * 1.25, 1.0)) - .46 * s * s)
        }
        // точек на губе мало, и углы между ними было бы видно
        repeat(2) {
            var before = line[0]
            for (i in 1 until COUNT - 1) {
                val now = line[i * 2]
                line[i * 2] = (before + 2 * now + line[i * 2 + 2]) / 4
                before = now
            }
        }
    }

    /** Высота края губы; за уголками усы загибаются вниз. */
    private fun lipAt(x: Double): Double {
        val last = LIP.size - 1
        if (x <= lipX[0]) return lipY[0] + (x - lipX[0]) * .35
        if (x >= lipX[last]) return lipY[last] - (x - lipX[last]) * .35
        var j = 1
        while (lipX[j] < x) j++
        return mix(lipY[j - 1], lipY[j], (x - lipX[j - 1]) / (lipX[j] - lipX[j - 1]))
    }

    /** Полные щёки стягивают кожу губы, а пена держит свою форму: рисуем её мимо кистей и только опускаем вместе с губой. После [TipsyMime.pose]. */
    fun fit() {
        keep = smooth(.02, .45, face.mime.puffed)
        drop = 0.0
        if (keep <= 0) return
        val x = face.across(LIP[LIP.size / 2])
        val y = face.down(FaceMesh.LIP_TOP)
        repeat(4) { drop += (y - face.mime.brushes.pressed(x, y + drop)) * .8 }
        drop = clamp(drop, -.05, .05)
    }

    companion object {
        const val COUNT = 17

        /** Верхний край верхней губы. */
        private val LIP = intArrayOf(61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291)
    }
}
