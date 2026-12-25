package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Что и когда вылетает из одного лица: пар, огонь с искрами, дымок после рыка, колечко, осыпающаяся копоть. Порядок случайных чисел —
 * как в образце: переставишь — и дым ляжет иначе.
 */
internal class RageBursts {

    /**
     * Сколько каждого ещё должны: в шаге рождается не целое число. Сначала чуть больше нуля: 66 в секунду шагами по 1/72 складываются ровно в
     * целое, и шаг рождения зависел бы от последнего знака часов.
     */
    private val owed = DoubleArray(7) { START }

    /** Колечко уже вылетело. Лицо, которое пришло позже, останется без него. */
    var hasRing = false
        private set
    var ringX = 0.0
        private set
    var ringY = 0.0
        private set
    private val air = RageAir()

    fun clear() {
        owed.fill(START)
        hasRing = false
    }

    /** @param t конец шага. @param mood то, что было в начале кадра. @param thin доля клубов: лиц много — на каждом их меньше. */
    fun step(f: RageFace, mood: RageMood, t: Double, dt: Double, thin: Double, width: Int, height: Int) {
        // пропавшее лицо больше ничего не выпускает
        if (f.lost == 0.0) {
            if (mood.steam > .05) steam(f, mood.steam, t, dt, thin)
            val fire = RageTimeline.fire(t)
            if (fire > .02) fire(f, fire, dt, thin, width, height)
            val tail = bump(t, RageTimeline.FIRE + .40, RageTimeline.FIRE + .50, RageTimeline.SHUT, RageTimeline.CALM)
            if (tail > .05) smoulder(f, tail, dt, thin)
            if (!hasRing && t >= RageTimeline.RING && t < RageTimeline.RING + .3) ring(f)
            if (t > RageTimeline.FALL && t < RageTimeline.CLEAN) soot(f, t, dt, thin)
        }
        f.smoke.move(f, t, dt, air)
        f.sparks.move(f.size, t, dt, air)
    }

    /** Сколько родится за шаг. @param rate в секунду. */
    private fun many(kind: Int, rate: Double, dt: Double, thin: Double): Int {
        owed[kind] += rate * thin * dt
        val n = floor(owed[kind])
        owed[kind] -= n
        return n.toInt()
    }

    private fun steam(f: RageFace, power: Double, t: Double, dt: Double, thin: Double) {
        val s = f.size
        for (jet in 0 until RageJets.COUNT) {
            val isEar = jet < 2
            val strength = f.jets.data[jet * RageJets.STRIDE + RageJets.POWER]
            val fast = if (isEar) 6.4 * strength * (1 + .22 * sin(t * 47 + jet * 2)) else 3.9
            val n = many(jet, if (isEar) 66.0 else 58.0, dt, thin)
            for (k in n - 1 downTo 0) {
                val v = s * fast * sqrt(power) * (.75 + (if (isEar) .45 else .5) * f.random())
                val age = dt * (k + f.random()) / (k + 1)
                if (isEar) {
                    val o = jet * RageJets.STRIDE
                    val floor = if (f.jets.data[o + RageJets.FLOOR] > 0) f.jets.data[o + RageJets.Z] - .05 * s else RagePuffs.BOTTOMLESS
                    puff(f, jet, v, .15, .020 * s, .215, 1.05, .75, if (strength < 1) .74 else 1.0, 1.0, age, floor)
                } else {
                    puff(f, jet, v, .13, .011 * s, .165, .55, .45, 1.0, .85, age, f.jets.data[jet * RageJets.STRIDE + RageJets.Z])
                }
            }
        }
    }

    /** @param wide насколько разлетаются. @param life @param more сколько живёт: не меньше и насколько больше. */
    private fun puff(
        f: RageFace, jet: Int, v: Double, wide: Double, radius: Double, growth: Double, life: Double, more: Double, share: Double,
        opacity: Double, age: Double, floor: Double,
    ) {
        val d = f.jets.data
        val o = jet * RageJets.STRIDE
        f.smoke.add(
            f, d[o + RageJets.X], d[o + RageJets.Y], d[o + RageJets.Z],
            d[o + RageJets.DX] * v + f.spread(wide) * v, d[o + RageJets.DY] * v + f.spread(wide) * v, d[o + RageJets.DZ] * v + f.spread(wide) * v,
            radius, growth, (life + more * f.random()) * share, isFire = false, heat = 0.0, opacity, age, floor,
        )
    }

    private fun fire(f: RageFace, fire: Double, dt: Double, thin: Double, width: Int, height: Int) {
        val s = f.size
        val z = f.height(FaceMesh.LIP_BOTTOM) - .02 * s
        val mouth = mix(f.mime.up, f.mime.low, .55)
        val x = RageView.flat(f.screenX(0.0, mouth), width, z / s)
        val y = RageView.flat(f.screenY(0.0, mouth), height, z / s)
        for (k in many(4, 112.0, dt, thin) - 1 downTo 0) {
            val v = s * 4.6 * fire * (.55 + .7 * f.random())
            val age = dt * (k + f.random()) / (k + 1)
            f.smoke.add(
                f, x + f.spread(.05) * s, y + f.spread(.05) * s, z,
                (f.forwardX * .9 + f.spread(.30)) * v, (f.forwardY * .35 + .42 + f.spread(.24)) * v, (.95 + f.spread(.2)) * v,
                .050 * s, .20, .40 + .40 * f.random(), isFire = true, heat = 1.02 + .45 * f.random(), 1.0, age, z,
            )
        }
        repeat(many(5, 120.0, dt, thin)) {
            val v = s * 5 * (.4 + f.random())
            f.sparks.add(
                x, y, (f.forwardX * .5 + f.spread(.9)) * v, (f.forwardY * .5 + f.spread(.8)) * v - .5 * s,
                s * (.0016 + .003 * f.random().let { it * it }), .35 + .6 * f.random(), dark = 0.0, heat = 1 + f.random() * .6, weight = 1.6,
            )
        }
    }

    /** Дымок из пасти, когда огонь кончился. */
    private fun smoulder(f: RageFace, power: Double, dt: Double, thin: Double) {
        val s = f.size
        val mouth = mix(f.mime.up, f.mime.low, .4)
        val z = f.height(FaceMesh.LIP_BOTTOM) + .01 * s
        repeat(many(6, 34 * power, dt, thin)) {
            f.smoke.add(
                f, f.screenX(0.0, mouth) + f.spread(.05) * s, f.screenY(0.0, mouth), z,
                f.spread(.25) * s, (-1.1 + f.spread(.3)) * s, (.4 + .3 * f.random()) * s,
                .032 * s, .13, .45 + .3 * f.random(), isFire = true, heat = .10, .6, dt * f.random(),
            )
        }
    }

    private fun ring(f: RageFace) {
        hasRing = true
        val s = f.size
        val mouth = mix(f.mime.up, f.mime.low, .5)
        ringX = f.screenX(0.0, mouth)
        ringY = f.screenY(0.0, mouth)
        repeat(7) {
            f.smoke.add(
                f, ringX, ringY, f.height(FaceMesh.LIP_TOP) + .04 * s,
                (f.forwardX * .5 + f.spread(.35)) * s, (.1 + f.spread(.25)) * s, .7 * s,
                .016 * s, .12, .3 + .2 * f.random(), isFire = false, heat = 0.0, .55, 0.0,
            )
        }
    }

    /** Копоть осыпается сверху вниз. */
    private fun soot(f: RageFace, t: Double, dt: Double, thin: Double) {
        val s = f.size
        val line = mix(-.62, .42, RageTimeline.step(RageTimeline.FALL, RageTimeline.CLEAN - .06, t))
        val half = sqrt(max(1 - ((line + .15) / .62).let { it * it }, .1))
        repeat(many(5, 420.0, dt, thin)) {
            val across = f.spread(.36) * half + f.middleX
            val down = line + f.spread(.04)
            f.sparks.add(
                f.screenX(across, down), f.screenY(across, down), f.spread(.25) * s, (.2 + .5 * f.random()) * s,
                s * (.0009 + .0022 * f.random().let { it * it * it }), .30 + .35 * f.random(), dark = .8, heat = 0.0, weight = 4.5,
            )
        }
    }

    private companion object {
        const val START = .001
    }
}
