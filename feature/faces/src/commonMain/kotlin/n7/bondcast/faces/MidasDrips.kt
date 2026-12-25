package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Всё золото вне лица: струя сверху, потёки на челюсти, капли. Каждый кусок — нить с тяжёлым концом. */
internal class MidasDrips {

    /** Начало и конец; радиусы корня, шейки, конца и спрятанная доля корня; свет, жар, волна, место по высоте лица. */
    val threads = VertexStream(MidasScene.FACES * MOST, 4, 4, 4)

    /** Пока лицо теряется, всё, что на нём висит, тоньше. */
    private var scale = 1.0

    // куда висят потёки: застывшие наклоняются с головой, жидкие — всегда вниз
    private var downX = 0.0
    private var downY = 1.0

    fun clear() {
        threads.count = 0
    }

    /** @param bottom низ кадра. */
    fun build(f: MidasFace, t: Double, bottom: Double) {
        f.stream = 0.0
        scale = f.shown
        if (scale > 0) {
            if (t < MidasTimeline.CALM) pour(f, t)
            aim(f, t)
            for (i in 0 until COUNT) hang(f, i, t)
            dripNose(f, t)
        }
        scale = 1.0
        fall(f, t, bottom)
    }

    /** Сначала падает тяжёлая голова струи, в конце убегает её хвост. */
    private fun pour(f: MidasFace, t: Double) {
        val s = f.size
        val x = between(f, FaceMesh.FOREHEAD, BROW, .45, 0)
        val y = between(f, FaceMesh.FOREHEAD, BROW, .45, 1)
        val top = min(-s * .08, y - s * .5)
        val way = y - top
        val head = top + way * clamp((t + .02) / MidasTimeline.HIT, 0.0, 1.0).pow(1.7)
        val tail = top - s * .1 +
            (way + s * .1) * clamp((t - MidasTimeline.THIN) / (MidasTimeline.DRY - MidasTimeline.THIN), 0.0, 1.0).pow(1.8)
        val hit = smooth(MidasTimeline.HIT - .03, MidasTimeline.HIT + .06, t)
        val merge = smooth(MidasTimeline.HIT + .08, MidasTimeline.HIT + .20, t)
        val r = s * .034 * (1 - .55 * smooth(MidasTimeline.THIN - .15, MidasTimeline.DRY, t))
        val lean = sin(t * 5.2 + 1) * s * .012
        if (head - tail > s * .01) {
            add(x + lean, tail, x, head + s * .012 * hit, r * .95, r, r * mix(1.35, 1.0, merge), -merge * s * .07, .45, -.4, 1 + t * 58)
            add(
                x + lean + sin(t * 6 + 2) * r * 1.2, tail - s * .03, x + sin(t * 7.5) * r * 1.5, head - s * .03 * (1 - hit),
                r * .42, r * .5, r * .55, -merge * s * .06, .45, -.4, 9 + t * 64,
            )
        }
        f.stream = hit * (1 - smooth(MidasTimeline.DRY - .06, MidasTimeline.CALM, t))
    }

    private fun aim(f: MidasFace, t: Double) {
        downX = 0.0
        downY = 1.0
        if (!f.isCaught) return
        val e = length(f.axisAcross[0], f.axisAcross[1]).orOne()
        val k = 1 - smooth(MidasTimeline.MELT, 3.7, t)
        val x = mix(0.0, f.axisX * f.solidAcross / e - f.axisY * f.solidDown / e, k)
        val y = mix(1.0, f.axisY * f.solidAcross / e + f.axisX * f.solidDown / e, k)
        val l = length(x, y).orOne()
        downX = x / l
        downY = y / l
    }

    /** Потёк на челюсти: вырос, застыл, а при таянии набухает, тянется и роняет каплю за каплей. */
    private fun hang(f: MidasFace, i: Int, t: Double) {
        val birth = BIRTH[i]
        if (t < birth) return
        val along = PLACE[i] * (JAW.size - 1)
        val n = min(floor(along).toInt(), JAW.size - 2)
        val x = between(f, JAW[n], JAW[n + 1], along - n, 0)
        val y = between(f, JAW[n], JAW[n + 1], along - n, 1)
        val s = f.size
        val r = RADIUS[i]
        val grow = 1 - exp(-max(0.0, min(t, 1.7) - birth) * 4.2)
        var long = LENGTH[i] * grow
        var root = r * mix(1.4, 3.0, grow)
        var neck = r * .52
        var tip = r * smooth(0.0, .22, t - birth)
        val start = 3.52 + ORDER[i] * .5
        val cycles = (t - start) / (.235 + .05 * hash(i, 5))
        if (cycles >= 0) {
            val cycle = floor(cycles).toInt()
            val part = cycles - cycle
            val amount = 1 - smooth(4.30, 4.62, t)
            if (cycle + 1 > f.fallen[i] && cycle < FALLS && amount > .1) {
                if (cycle >= 1 || ORDER[i] < .5) {
                    val drop = r * (1.35 + .55 * hash(i, 9 + cycle)) * s
                    f.drops.add(x + downX * long * s * 1.15, y + downY * long * s * 1.15, f.driftX * .55, f.driftY * .4 + s * .5, drop, t)
                }
                f.fallen[i] = cycle + 1
            }
            long = mix(LENGTH[i] * .35, LENGTH[i] * (1.1 + .5 * hash(i, 3 + cycle)), part * part) * amount
            tip = r * mix(.75, 1.25 * (1.05 + .75 * hash(i, 9 + cycle)), smooth(.1, 1.0, part)) * amount
            neck = r * mix(.75, .34, part) * amount
            root *= amount
        } else if (t > MidasTimeline.MELT) {
            val g = smooth(MidasTimeline.MELT, start, t)
            long *= 1 + .5 * g
            tip *= 1 + .45 * g
            neck *= 1 - .25 * g
        }
        if (tip < .001) return
        // корень — внутри маски
        val back = .022 * s
        add(
            x - downX * back, y - downY * back, x + downX * long * s, y + downY * long * s, root * s, neck * s, tip * s,
            back * 1.6 / (long * s + back), (1 - MidasTimeline.solidDrips(t)) * .7, .5,
        )
    }

    /** Последняя капля: набирается на кончике носа, висит, падает, а ниточка отскакивает. */
    private fun dripNose(f: MidasFace, t: Double) {
        if (t <= 4.05) return
        val s = f.size
        val x = between(f, FaceMesh.NOSE, NOSE_BASE, .55, 0)
        val y = between(f, FaceMesh.NOSE, NOSE_BASE, .65, 1)
        if (!f.isNoseGone && f.shown == 1.0) {
            val e = smooth(4.42, 4.60, t)
            val r = s * .0215 * smooth(4.05, 4.5, t)
            val long = r * .7 + s * .055 * e * e
            if (t < 4.60) {
                add(x, y - r * .3, x, y + long + r * .4, r * mix(.9, .35, e), r * mix(.8, .22, e), r, 0.0, .25, .1)
            } else {
                f.isNoseGone = true
                f.drops.add(x, y + long, f.driftX * .6, f.driftY * .5 + s * .25, r, t)
            }
        }
        if (f.isNoseGone && t < 4.72) {
            val k = 1 - smooth(4.60, 4.72, t)
            add(x, y - s * .004, x, y + s * .03 * k, s * .008 * k, s * .004 * k, s * .006 * k, 0.0, .2, .1)
        }
    }

    private fun fall(f: MidasFace, t: Double, bottom: Double) {
        val s = f.size
        f.drops.drop(t, bottom + s)
        val d = f.drops.data
        for (i in 0 until f.drops.count) {
            val o = i * MidasDrops.STRIDE
            val a = t - d[o + MidasDrops.BORN]
            val sideways = d[o + MidasDrops.SPEED_X]
            val x = d[o + MidasDrops.X] + sideways * a
            val y = d[o + MidasDrops.Y] + d[o + MidasDrops.SPEED_Y] * a + .5 * GRAVITY * s * a * a
            val down = d[o + MidasDrops.SPEED_Y] + GRAVITY * s * a
            val speed = length(sideways, down).orOne()
            val radius = d[o + MidasDrops.RADIUS]
            val tail = radius * mix(3.4, 1.1, smooth(0.0, .16, a)) + min(down * .006, s * .07)
            val r = radius * (1 + .10 * sin(a * 46) * exp(-a * 7)) * (1 - smooth(4.90, 4.98, t))
            add(
                x - sideways / speed * tail, y - down / speed * tail, x, y,
                r * mix(.18, .55, smooth(.02, .2, a)), r * .62, r, 0.0, .3, .5,
            )
        }
    }

    private fun between(f: MidasFace, a: Int, b: Int, share: Double, axis: Int) = mix(f.points[a * 3 + axis], f.points[b * 3 + axis], share)

    private fun add(
        fromX: Double, fromY: Double, toX: Double, toY: Double, root: Double, neck: Double, tip: Double, hidden: Double, heat: Double, place: Double,
        wave: Double = 0.0,
    ) {
        if (threads.isFull || max(root, tip) * scale < .4) return
        val o = threads.next()
        val d = threads.data
        d[o] = fromX
        d[o + 1] = fromY
        d[o + 2] = toX
        d[o + 3] = toY
        d[o + 4] = root * scale
        d[o + 5] = neck * scale
        d[o + 6] = tip * scale
        d[o + 7] = hidden
        d[o + 8] = 1.0
        d[o + 9] = heat
        d[o + 10] = wave
        d[o + 11] = place
    }

    companion object {
        private val JAW = intArrayOf(172, 136, 150, 149, 176, 148, 152, 377, 400, 378, 379, 365, 397)

        // потёки: место вдоль челюсти, рождение, длина, радиус кончика, очередь при таянии
        private val PLACE = doubleArrayOf(.47, .36, .60, .25, .73)
        private val BIRTH = doubleArrayOf(1.00, 1.08, 1.04, 1.16, 1.12)
        private val LENGTH = doubleArrayOf(.135, .070, .095, .040, .048)
        private val RADIUS = doubleArrayOf(.0200, .0140, .0165, .0110, .0120)
        private val ORDER = doubleArrayOf(.02, .16, .10, .30, .26)
        val COUNT = PLACE.size

        /** Капель с одного потёка. */
        private const val FALLS = 4

        /** Нитей на лицо. */
        private const val MOST = 48

        /** Высот лица в секунду за секунду. */
        private const val GRAVITY = 13.0
        private const val BROW = 151
        private const val NOSE_BASE = 2
    }
}
