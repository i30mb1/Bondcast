package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Пути света вокруг массы 1: по ним [HoleShaders.HOLE] рисует настоящую дыру. Строка — насколько мимо летит луч, у самого края тени строки
 * чаще; столбец — угол 0..3π от зрителя; число — единица, делённая на расстояние до дыры.
 */
internal class HoleRays {

    /** Для [ArtGpu.table]: нужно только первое число из четырёх. */
    val data = FloatArray(WIDTH * HEIGHT * 4)
    private var row = 0

    // состояние луча
    private var u = 0.0
    private var v = 0.0

    /** Ещё [rows] строк; true — готово. */
    fun fill(rows: Int): Boolean {
        repeat(rows) { if (row < HEIGHT) trace(row++) }
        return row == HEIGHT
    }

    private fun trace(row: Int) {
        val x = (row + .5) / HEIGHT * 2 - 1
        val past = max(EDGE + sign(x) * x * x * (if (x > 0) FARTHEST - EDGE else EDGE), .02)
        u = 0.0
        v = 1 / past
        // упал в дыру или улетел: дальше считать нечего
        var end = Double.NaN
        for (i in 0 until WIDTH) {
            data[(row * WIDTH + i) * 4] = (if (end.isNaN()) clamp(u, AWAY, FALLEN) else end).toFloat()
            var k = 0
            while (k < STEPS && end.isNaN()) {
                step()
                if (u > FALLEN) end = FALLEN
                if (u < AWAY) end = AWAY
                k++
            }
        }
    }

    /** Рунге — Кутта: u'' = 3u² − u. */
    private fun step() {
        val v1 = v + pull(u) * STEP / 2
        val u1 = u + v * STEP / 2
        val v2 = v + pull(u1) * STEP / 2
        val u2 = u + v1 * STEP / 2
        val v3 = v + pull(u2) * STEP
        val u3 = u + v2 * STEP
        val du = (v + 2 * v1 + 2 * v2 + v3) / 6
        val dv = (pull(u) + 2 * pull(u1) + 2 * pull(u2) + pull(u3)) / 6
        u += du * STEP
        v += dv * STEP
    }

    private fun pull(u: Double) = 3 * u * u - u

    companion object {
        const val WIDTH = 192
        const val HEIGHT = 256

        /** Дальше картинка дыры не заходит: её половина — 16 масс. */
        const val FARTHEST = 16 * 1.42

        /** Край тени. */
        private val EDGE = sqrt(27.0)
        private const val STEPS = 6
        private const val STEP = 3 * PI / (WIDTH - 1) / STEPS
        private const val FALLEN = .7
        private const val AWAY = -.2
    }
}
