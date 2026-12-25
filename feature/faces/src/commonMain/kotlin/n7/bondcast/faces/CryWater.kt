package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Вода всех лиц на экране: струи и потоки по щекам — в [blobs], капли, слёзы и пузырь — в [drops]. Саму воду считает [CryTears]. */
internal class CryWater {

    /** Отрезки: два конца; толщина на концах, место в шуме; доля, плёнка на коже (меньше нуля — гладкая струя). */
    val blobs = VertexStream(BLOBS, 4, 4, 2)

    /** Место, радиус, видимость; движение (у капли на стекле — хвост, у пузыря — насколько порван), вид, случайное. */
    val drops = VertexStream(DROPS, 4, 4)

    /** Вода тает вместе с пропавшим лицом. */
    private var share = 1.0

    // ответ project
    private var screenX = 0.0
    private var screenY = 0.0
    private var zoom = 0.0

    // ответ well
    private var wellX = 0.0
    private var wellY = 0.0
    private var wellR = 0.0

    private val path = Floats(PATH * 2)

    /** Насколько видна кожа вдоль [path]: за краем лица воды нет. */
    private val seen = Floats(PATH)

    fun clear() {
        blobs.count = 0
        drops.count = 0
    }

    /** @param width ширина кадра в точках */
    fun add(f: CryFace, mood: CryMood, width: Int) {
        share = f.shown
        hoses(f, width / 2.0)
        val run = CryTimeline.run(mood.time)
        val dry = CryTimeline.dry(mood.time)
        if (run > 0 && dry > .02) for (e in f.eyes) lid(f, e, mood, run, dry)
        flying(f, width / 2.0)
        if (run > 0 && dry > 0) for (e in f.eyes) for (k in 0..2) cheek(f, e, k, mood, run, dry)
        lastTear(f, mood.time)
        bubble(f, mood.time)
    }

    /** Капля на стекле, см. [CryGlass]. @param share видимость самого близкого лица */
    fun addGlass(x: Double, y: Double, r: Double, alpha: Double, tail: Double, seed: Double, share: Double) {
        this.share = share
        drop(x, y, r, alpha, tail, 0.0, GLASS, seed)
    }

    private fun blob(
        x0: Double, y0: Double, x1: Double, y1: Double, r0: Double, r1: Double, u0: Double, u1: Double, dose: Double, film: Double,
    ) {
        if (blobs.isFull || max(r0, r1) * share < .35) return
        val d = blobs.data
        val o = blobs.next()
        d[o] = x0
        d[o + 1] = y0
        d[o + 2] = x1
        d[o + 3] = y1
        d[o + 4] = r0 * share
        d[o + 5] = r1 * share
        d[o + 6] = u0
        d[o + 7] = u1
        d[o + 8] = dose
        d[o + 9] = film
    }

    private fun drop(x: Double, y: Double, r: Double, alpha: Double, bx: Double, by: Double, kind: Double, seed: Double) {
        if (drops.isFull) return
        val d = drops.data
        val o = drops.next()
        d[o] = x
        d[o + 1] = y
        d[o + 2] = r
        d[o + 3] = alpha * share
        d[o + 4] = bx
        d[o + 5] = by
        d[o + 6] = kind
        d[o + 7] = seed
    }

    private fun project(from: Floats, o: Int, middle: Double, horizon: Double) {
        zoom = CAMERA / max(CAMERA + from[o + 2], .4)
        screenX = middle + from[o] * zoom
        screenY = horizon + from[o + 1] * zoom
    }

    // ---------- струи

    private fun hoses(f: CryFace, middle: Double) {
        val w = f.tears
        val n = w.nodes
        for (id in 0 until 2 * CryTears.STRANDS) for (i in 0 until CryTears.NODES - 1) {
            val a = (id * CryTears.NODES + (w.head[id] - i + CryTears.NODES) % CryTears.NODES) * CryTears.NODE
            val b = (id * CryTears.NODES + (w.head[id] - i - 1 + 2 * CryTears.NODES) % CryTears.NODES) * CryTears.NODE
            if (n[a + CryTears.STATE] != 1.0 || n[b + CryTears.STATE] == 0.0) continue
            val bornA = n[a + CryTears.BORN]
            val bornB = n[b + CryTears.BORN]
            if (bornA - bornB > .02 || bornA < bornB) continue
            val dx = (n[a + CryTears.VX] - n[b + CryTears.VX]) / w.size
            val dy = (n[a + CryTears.VY] - n[b + CryTears.VY]) / w.size + CryTears.G * CryTears.STEP_S
            // оторвалось — ниток не тянет
            val pull = 1 - smooth(.22, .60, length(dx, dy))
            if (pull < .05) continue
            // с века сходит мокрой плёнкой, потом гладкая струя, а жгуты в ней — позже
            val old = w.time - bornA
            val root = 1 - smooth(.004, .044, old)
            val calm = if (root > .01) root else -.55 * (1 - smooth(.06, .26, old))
            project(n, a, middle, w.horizon)
            val ax = screenX
            val ay = screenY
            val ra = thickness(f, a, id, zoom) * pull
            project(n, b, middle, w.horizon)
            blob(ax, ay, screenX, screenY, ra, thickness(f, b, id, zoom) * pull, bornA * 1.5 + id * .13, bornB * 1.5 + id * .13, 1 - .52 * root, calm)
        }
    }

    private fun thickness(f: CryFace, o: Int, id: Int, zoom: Double): Double {
        val w = f.tears
        val isCore = CryTears.isCore(id % CryTears.STRANDS)
        val born = w.nodes[o + CryTears.BORN]
        val age = w.time - born
        val lump = wobble(born * 30, id * 5 + f.seed)
        val small = wobble(born * 57, id * 5 + 2 + f.seed)
        val tear = if (isCore) .85 * smooth(.20, .46, age) else 1.15 * smooth(.05, .24, age)
        val r = w.nodes[o + CryTears.RADIUS] * (1 + (if (isCore) .75 else .55) * smooth(.14, .40, age)) *
            clamp((.50 + lump * .8 + small * .35 - tear * .95) / .75, 0.0, 1.25)
        // тонкое исчезает совсем: проволока на воду не похожа
        return r * smooth(.0030, .0065, r) * mix(.80, 1.0, smooth(0.0, .05, age)) * w.size * zoom
    }

    /** Капли в полёте; мазок — за 1/60 секунды. */
    private fun flying(f: CryFace, middle: Double) {
        val w = f.tears
        val d = w.drops
        for (i in 0 until w.dropCount) {
            val o = i * CryTears.DROP
            project(d, o, middle, w.horizon)
            val r = d[o + CryTears.RADIUS] * w.size * zoom
            drop(
                screenX, screenY, max(r, .9), min(1.0, r / .9), d[o + CryTears.VX] / 60 * zoom, d[o + CryTears.VY] / 60 * zoom, FLYING,
                d[o + CryTears.SEED],
            )
        }
    }

    // ---------- на коже

    /** Вода прибывает по всему нижнему веку. */
    private fun lid(f: CryFace, e: CryEye, mood: CryMood, run: Double, dry: Double) {
        val t = mood.time
        for (k in 0 until WELLS) {
            well(f, e, mood, run, k)
            val x = wellX
            val y = wellY
            val r = wellR
            well(f, e, mood, run, k + 1)
            blob(x, y, wellX, wellY, r, wellR, t * 2 + k * .1, t * 2 + k * .1 + .1, .8 * dry, 1.0)
        }
    }

    private fun well(f: CryFace, e: CryEye, mood: CryMood, run: Double, k: Int) {
        val a = (k.toDouble() / WELLS * 2 - 1) * .62
        val sag = .012 * (1 - a * a * 3) + .007 * (wobble(mood.time * 9 + k * 1.3, 77 + e.index * 5) - .5)
        wellX = e.toX + f.axisX * a * e.width * f.size
        wellY = e.toY + (f.axisY * a * e.width + .002 + sag) * f.size
        wellR = f.size * .0115 * mix(.6, 1.1, min(mood.power, 1.0)) * run * (.5 + .9 * wobble(mood.time * 22 + k * 1.7, 50 + e.index * 9)) *
            (1 - .5 * a * a)
    }

    /** Поток по щеке номер [k]; первые два на каждом глазу сходят с подбородка каплями. */
    private fun cheek(f: CryFace, e: CryEye, k: Int, mood: CryMood, run: Double, dry: Double) {
        val t = mood.time
        val front = if (run >= 1) 9.0 else run * (.75 + .35 * hash(k + e.index * 3, f.seed + 9)) + .02
        trace(f, PATHS[e.index * 3 + k])
        val a = ACROSS[k] * e.width * f.size
        path[0] = e.toX + f.axisX * a
        path[1] = e.toY + f.axisY * a - .003 * f.size
        relax()
        val shift = 40 - t * 1.5 + k * .37
        var r = streamWidth(f, e, k, 0, mood, front, dry)
        for (i in 0 until PATH - 1) {
            val next = streamWidth(f, e, k, i + 1, mood, front, dry)
            val dose = .62 * dry * reached(front, i) * smooth(0.0, .4, seen[i])
            blob(path[i * 2], path[i * 2 + 1], path[i * 2 + 2], path[i * 2 + 3], r, next, i * .035 + shift, (i + 1) * .035 + shift, dose, 1.0)
            r = next
        }
        if (k == 2) return
        val c = e.index * 2 + k
        val x = path[PATH * 2 - 2]
        val y = path[PATH * 2 - 1]
        val isOpen = run >= 1 && seen[14] > .25
        val ends = f.tears.ends
        ends[c * CryTears.END] = x
        ends[c * CryTears.END + 1] = y
        ends[c * CryTears.END + 2] = if (isOpen) 1.0 else 0.0
        if (!isOpen || !CryTimeline.isDripping(t)) return
        val full = f.tears.dripAt(c, t) % 1
        val drop = f.size * .0135 * (.35 + .65 * full)
        drop(x, y + f.size * .012 * full, drop * 1.4, .62 * smooth(0.0, .3, full) * dry, .25 + .5 * full * full, 0.0, TEAR, 0.0)
    }

    /** Добежал ли поток до точки [i]. */
    private fun reached(front: Double, i: Int): Double = smooth(front, front - .16, i.toDouble() / (PATH - 1))

    private fun streamWidth(f: CryFace, e: CryEye, k: Int, i: Int, mood: CryMood, front: Double, dry: Double): Double {
        val s = i.toDouble() / (PATH - 1)
        return f.size * .0320 * MAIN[k] * seen[i] * (.40 + .95 * wobble(s * 6 - mood.time * 9.5, k * 7 + e.index * 31 + f.seed)) *
            (.5 + .5 * reached(front, i)) * mix(1.0, .80, s) * mix(.72, 1.08, min(mood.power, 1.0)) * mix(.6, 1.0, dry) *
            (1 + .5 * (1 - smooth(0.0, .14, s)))
    }

    /** [path] — гладкая линия по точкам лица. */
    private fun trace(f: CryFace, points: IntArray) {
        val last = points.size - 1
        for (i in 0 until PATH) {
            val s = i.toDouble() / (PATH - 1) * last
            val k = min(floor(s).toInt(), last - 1)
            val a = points[max(k - 1, 0)]
            val b = points[k]
            val c = points[k + 1]
            val d = points[min(k + 2, last)]
            val u = s - k
            f.move(curve(f.across(a), f.across(b), f.across(c), f.across(d), u), curve(f.down(a), f.down(b), f.down(c), f.down(d), u))
            path[i * 2] = f.movedX
            path[i * 2 + 1] = f.movedY
            seen[i] = min(smooth(.34, .62, f.normals.data[points[s.roundToInt()] * 3 + 2]), if (i > 0) seen[i - 1] else 1.0)
        }
    }

    /** Углы сетки сглаживаются, концы на месте. */
    private fun relax() {
        repeat(7) {
            for (axis in 0..1) {
                var last = path[axis]
                for (i in 1 until PATH - 1) {
                    val now = path[i * 2 + axis]
                    path[i * 2 + axis] = (last + 2 * now + path[i * 2 + 2 + axis]) / 4
                    last = now
                }
            }
        }
    }

    /** Последняя слеза: набухает на веке, катится, за ней мокрый след. */
    private fun lastTear(f: CryFace, t: Double) {
        if (t <= CryTimeline.LAST_TEAR - .22 || t >= 5.36) return
        val full = smooth(CryTimeline.LAST_TEAR - .22, CryTimeline.LAST_TEAR, t) * (1 - smooth(5.24, 5.35, t))
        val way = mix(0.0, .72, smooth(CryTimeline.LAST_TEAR, 5.30, t).pow(1.25))
        trace(f, PATHS[if (f.seed % 2 == 0) 3 else 0])
        relax()
        val at = way * (PATH - 1)
        val i = min(floor(at).toInt(), PATH - 2)
        if (full > .02) drop(
            mix(path[i * 2], path[i * 2 + 2], at - i), mix(path[i * 2 + 1], path[i * 2 + 3], at - i), f.size * .0215 * full, min(full * 3, 1.0),
            .30 + .5 * smooth(.02, .3, way) * (1 - smooth(.6, .72, way)), 0.0, TEAR, 0.0,
        )
        for (j in max(0, i - 12) until i) {
            val r = f.size * .0085 * full * smooth(i - 13.0, i - 2.0, j.toDouble())
            blob(path[j * 2], path[j * 2 + 1], path[j * 2 + 2], path[j * 2 + 3], r, r * 1.05, j * .03, (j + 1) * .03, .8, 1.0)
        }
    }

    /** Пузырь из носа, а после хлопка — его обрывки. */
    private fun bubble(f: CryFace, t: Double) {
        if (t <= CryTimeline.BLOW || t >= CryTimeline.POP + .085) return
        val gone = t - CryTimeline.POP
        drop(
            f.bubbleX, f.bubbleY, f.bubbleSize * (if (gone > 0) 1 + gone * 1.6 else 1.0), 1.0, if (gone > 0) .30 + gone * 7 else 0.0, t, BUBBLE,
            f.luck[7],
        )
    }

    private companion object {
        /** С запасом: у четырёх лиц во весь кадр меньше. Не влезет — последнее лицо потеряет часть воды. */
        const val BLOBS = 5200
        const val DROPS = 2000

        /** До камеры, в высотах лица. */
        const val CAMERA = 3.4

        // виды капель в шейдере
        const val FLYING = 0.0
        const val GLASS = 1.0
        const val BUBBLE = 2.0
        const val TEAR = 3.0

        const val WELLS = 7
        const val PATH = 34

        // у каждого из трёх потоков: место на веке, толщина
        val ACROSS = doubleArrayOf(.0, -.5, .5)
        val MAIN = doubleArrayOf(1.30, .85, .95)

        /** Точки, по которым слёзы бегут, по три потока на глаз. */
        val PATHS = arrayOf(
            intArrayOf(230, 119, 101, 205, 207, 214, 210, 169, 150, 149),
            intArrayOf(229, 118, 50, 187, 192, 138, 136, 150),
            intArrayOf(231, 120, 100, 203, 206, 216, 212, 202, 204, 194, 201),
            intArrayOf(450, 348, 330, 425, 427, 434, 430, 394, 379, 378),
            intArrayOf(449, 347, 280, 411, 416, 367, 365, 379),
            intArrayOf(451, 349, 329, 423, 426, 436, 432, 422, 424, 418, 421),
        )
    }
}
