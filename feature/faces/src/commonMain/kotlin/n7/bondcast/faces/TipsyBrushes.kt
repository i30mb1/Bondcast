package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.min

/**
 * Мягкие кисти, которые двигают кожу: каждая в своём кружке сдвигает и раздувает. Картинку ими двигает вершинный шейдер лица
 * ([TipsyShaders.FACE_VERTEX]), а здесь — то же для одной точки. Длины — в высотах лица.
 */
internal class TipsyBrushes(private val face: SlotFace) {

    /** Середина и сдвиг, в точках картинки. */
    val places = Floats(COUNT * 4)

    /** Единица на радиус поперёк и вниз, в точках картинки; на сколько раздувает туда и туда. */
    val shapes = Floats(COUNT * 4)

    /** Кисть у края кадра погнула бы край: там она слабее. Снизу можно, лицо там и так обрезано. */
    fun set(
        i: Int, x: Double, y: Double, toX: Double, toY: Double, radiusX: Double, radiusY: Double, swellX: Double, swellY: Double, frameWidth: Double,
    ) {
        val o = i * 4
        val s = face.size
        val px = face.screenX(x, y)
        val py = face.screenY(x, y)
        val near = smooth(.2, 1.8, min(min(px, frameWidth - px), py) / (min(radiusX, .12) * s))
        places[o] = px
        places[o + 1] = py
        places[o + 2] = (toX * near * face.axisX - toY * near * face.axisY) * s
        places[o + 3] = (toX * near * face.axisY + toY * near * face.axisX) * s
        shapes[o] = 1 / (radiusX * s)
        shapes[o + 1] = 1 / (radiusY * s)
        shapes[o + 2] = swellX * near
        shapes[o + 3] = swellY * near
    }

    /** На какой высоте лежала кожа, которую теперь видно в этом месте лица. */
    fun pressed(x: Double, y: Double): Double {
        val px = face.screenX(x, y)
        val py = face.screenY(x, y)
        var move = 0.0
        for (o in 0 until COUNT * 4 step 4) {
            val dx = px - places[o] - places[o + 2]
            val dy = py - places[o + 1] - places[o + 3]
            val u = dx * face.axisX + dy * face.axisY
            val v = dy * face.axisX - dx * face.axisY
            val a = u * shapes[o]
            val b = v * shapes[o + 1]
            move -= (v * shapes[o + 3] + places[o + 3] * face.axisX - places[o + 2] * face.axisY) * exp(-a * a - b * b)
        }
        return y + move / face.size
    }

    companion object {
        const val COUNT = 14
    }
}
