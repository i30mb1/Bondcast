package n7.bondcast.faces

import kotlin.math.cos
import kotlin.math.sin

/** Завихрения воздуха из нескольких крутящихся волн: в них дым ни сжимается, ни редеет. */
internal class RageAir {

    var x = 0.0
        private set
    var y = 0.0
        private set
    var z = 0.0
        private set

    /** @param x @param y @param z место в высотах лица. */
    fun at(x: Double, y: Double, z: Double, t: Double) {
        var a = 0.0
        var b = 0.0
        var c = 0.0
        var k = 4.2
        var w = 1.0
        for (i in 0..2) {
            val p = t * (1.6 + i * 1.4) + i * 2.1
            a += w * (sin(k * y + p) + cos(k * z * 1.1 - p * .7))
            b += w * (sin(k * z + p * .8 + 1.3) + cos(k * x * 1.05 + p))
            c += w * (sin(k * x - p * .9 + .4) + cos(k * y * .95 + p * 1.1))
            k *= 2.1
            w *= .62
        }
        this.x = a
        this.y = b
        this.z = c
    }
}
