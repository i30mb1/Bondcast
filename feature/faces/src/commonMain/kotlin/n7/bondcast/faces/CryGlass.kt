package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Капли, долетевшие до камеры: одно стекло на всех, подальше от лиц. */
internal class CryGlass(private val dice: CryDice) {

    /** По [DROP] чисел: x, y, радиус, когда упала, сколько держится, скорость, случайное. */
    private val drops = Floats(CryTimeline.GLASS.size * DROP)
    private var count = 0
    private var next = 0

    fun restart() {
        wipe()
        next = 0
    }

    /** Кадр сменил размер: прежние места не годятся. */
    fun wipe() {
        count = 0
    }

    /** @param faces первые [seen] — в кадре. */
    fun advance(t: Double, dt: Double, faces: Array<CryFace>, seen: Int, width: Int, height: Int) {
        val short = min(width, height).toDouble()
        while (next < CryTimeline.GLASS.size && t >= CryTimeline.GLASS[next]) {
            // камера молчала или лица не было: пропущенные не шлёпаются все разом
            if (t - CryTimeline.GLASS[next++] < LATE_S) splash(t, faces, seen, width, height)
        }
        for (i in 0 until count) {
            val o = i * DROP
            val age = t - drops[o + 3] - drops[o + 4]
            if (age <= 0) continue
            val goal = short * (.10 + 1.1 * smooth(.25, .75, wobble(age * 5 + drops[o + 6] * 9, 17 + i))) * (drops[o + 2] / short * 28) * min(age * 5, 1.0)
            drops[o + 5] += (goal - drops[o + 5]) * min(1.0, dt * 12)
            drops[o + 1] += drops[o + 5] * dt
            drops[o] += sin(drops[o + 1] / short * 26 + drops[o + 6] * 6) * drops[o + 5] * dt * .12
        }
    }

    /** Из дюжины мест — самое свободное. */
    private fun splash(t: Double, faces: Array<CryFace>, seen: Int, width: Int, height: Int) {
        val short = min(width, height).toDouble()
        var best = -1.0
        var bestX = 0.0
        var bestY = 0.0
        repeat(12) {
            val v = dice.next() * 2 - 1
            // ближе к краям чаще
            val x = (.5 + .46 * sign(v) * sqrt(abs(v))) * width
            val y = (.06 + .72 * dice.next()) * height
            var free = 1.5
            for (k in 0 until seen) {
                val f = faces[k]
                val a = (x - clamp(x, f.mostLeft, f.mostRight)) / f.size
                val b = (y - f.y) / f.size + .28
                free = min(free, sqrt(a * a / .26 + b * b / .50))
            }
            for (j in 0 until count) free = min(free, length(x - drops[j * DROP], y - drops[j * DROP + 1]) / short * 2.4)
            if (free <= best) return@repeat
            best = free
            bestX = x
            bestY = y
        }
        val o = count++ * DROP
        drops[o] = bestX
        drops[o + 1] = bestY
        drops[o + 2] = short * (.022 + .030 * dice.next().pow(1.6))
        drops[o + 3] = t
        drops[o + 4] = .10 + .45 * dice.next()
        drops[o + 5] = 0.0
        drops[o + 6] = dice.next()
    }

    /** @param share видимость самого заметного лица: без лиц и стекло сухое. */
    fun fill(water: CryWater, t: Double, share: Double, width: Int, height: Int) {
        for (i in 0 until count) {
            val o = i * DROP
            val age = t - drops[o + 3]
            val shown = (1 - smooth(3.5, 4.1, t)) * smooth(0.0, .03, age)
            if (shown <= 0 || drops[o + 1] >= height * 1.1) continue
            val r = drops[o + 2] * mix(1.0, .75, smooth(.4, 2.0, age)) * (1 + .25 * tail(age, 60.0, 16.0))
            water.addGlass(drops[o], drops[o + 1], r, shown, clamp(drops[o + 5] / min(width, height) * .9, 0.0, 1.3), drops[o + 6], share)
        }
    }

    private companion object {
        const val DROP = 7

        /** Капля ещё успевает упасть: в темноте кадр длится и десятую секунды. */
        const val LATE_S = .15
    }
}
