package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Из узлов, ниток и капель — куски жидкости для видеочипа.
 *
 * @param cell пикселей кадра в точке поля: тоньше неё кусок не нарисовать, вместо этого он бледнеет
 */
internal class VomitLiquid(private val isStriped: Boolean, cell: Double) {

    /** Куски: концы; радиусы и возраст концов; место поперёк, цвет, сила, высота лица; вид (0 отрезок, 1 капля, 2 комок), зерно, доля струи. */
    val segments = VertexStream(5200, 4, 4, 4, 4)

    /** Капли и еда поверх: место и вытянутость; радиус, высота лица, цвет; зерно, прозрачность, лицо, вид еды или 0. */
    val drops = VertexStream(700, 4, 4, 4)

    private val thinnest = 1.4 * cell
    private var now = 0.0
    private var ahead = 0.0

    // точка на экране: x, y, масштаб
    private val a = Floats(3)
    private val b = Floats(3)
    private val at = Floats(3)

    /** Узлов до переднего и до заднего конца куска пряди. */
    private val lead = IntArray(Knot.COUNT)
    private val trail = IntArray(Knot.COUNT)

    /** @param ahead сколько прошло от последнего шага до кадра: движение доводим. */
    fun build(faces: Array<VomitFace>, spray: VomitSpray, t: Double, ahead: Double) {
        now = t
        this.ahead = ahead
        segments.count = 0
        drops.count = 0
        for (f in faces) {
            if (!f.isUsed) continue
            f.box[0] = 1e9
            f.box[1] = 1e9
            f.box[2] = -1e9
            f.box[3] = -1e9
            for (i in 0 until Strand.COUNT) strand(f, i)
            f.lipLow = f.height(FaceMesh.LIP_BOTTOM)
            if (f.shown == 0.0) continue
            throat(f, t)
            lips(f, t)
            for (i in 0 until Drool.COUNT) drool(f, i, t)
        }
        if (t > VomitTimeline.READY) flying(faces, spray, t)
    }

    /** Ближе к зрителю — крупнее и дальше от рта. */
    private fun project(f: VomitFace, x: Double, y: Double, z: Double, out: Floats) {
        val p = 1 / (1 - clamp(z / (3.4 * f.size), -.2, .5))
        out[0] = f.x + (x - f.x) * p
        out[1] = f.y + (y - f.y) * p
        out[2] = p
    }

    private fun advance(f: VomitFace, o: Int) {
        val n = f.knots
        val hold = mix(1.0, .5, smooth(0.0, .35, n[o + Knot.AGE])) * ahead
        at[0] = n[o + Knot.X] + n[o + Knot.VX] * ahead + f.speedX * hold
        at[1] = n[o + Knot.Y] + n[o + Knot.VY] * ahead + f.speedY * hold
        at[2] = n[o + Knot.Z] + n[o + Knot.VZ] * ahead
    }

    /** @param born0 @param born1 когда родились концы. @param share какая часть — текущая струя, а не плёнка и нитки. */
    private fun segment(
        f: VomitFace, x0: Double, y0: Double, x1: Double, y1: Double, radius0: Double, radius1: Double, born0: Double, born1: Double,
        place: Double, color: Double, strength: Double, kind: Int, seed: Double, share: Double,
    ) {
        if (segments.isFull) return
        var r0 = radius0
        var r1 = radius1
        var amp = strength
        if (r0 < thinnest) {
            if (kind == SEGMENT || r1 < thinnest) amp *= max(r0, r1) / thinnest
            r0 = thinnest
        }
        if (r1 < thinnest) r1 = thinnest
        val reach = max(r0, r1) * 2
        val box = f.box
        box[0] = min(box[0], min(x0, x1) - reach)
        box[1] = min(box[1], min(y0, y1) - reach)
        box[2] = max(box[2], max(x0, x1) + reach)
        box[3] = max(box[3], max(y0, y1) + reach)
        val d = segments.data
        val o = segments.next()
        d[o] = x0
        d[o + 1] = y0
        d[o + 2] = x1
        d[o + 3] = y1
        d[o + 4] = r0
        d[o + 5] = r1
        d[o + 6] = now - born0
        d[o + 7] = now - born1
        d[o + 8] = place
        d[o + 9] = color
        d[o + 10] = amp
        d[o + 11] = f.size
        d[o + 12] = kind.toDouble()
        d[o + 13] = seed
        d[o + 14] = share
    }

    private fun drop(
        f: VomitFace, x: Double, y: Double, dx: Double, dy: Double, r: Double, color: Double, seed: Double, alpha: Double, food: Double,
    ) {
        if (drops.isFull) return
        val d = drops.data
        val o = drops.next()
        d[o] = x
        d[o + 1] = y
        d[o + 2] = dx
        d[o + 3] = dy
        d[o + 4] = r
        d[o + 5] = f.size
        d[o + 6] = color
        d[o + 8] = seed
        d[o + 9] = alpha
        d[o + 10] = f.slot.toDouble()
        d[o + 11] = food
    }

    // ---------- пряди

    private fun fat(f: VomitFace, i: Int) = .85 + .70 * hash(i * 7 + f.slot, 31)

    /** Пелена на концах круглая, а нить сходит на остриё с каплей. */
    private fun radius(f: VomitFace, i: Int, j: Int, o: Int, scale: Double): Double {
        val n = f.knots
        val front = min(lead[j], 5)
        val back = min(trail[j], 5)
        if (i < Strand.CORE) {
            return n[o + Knot.R] * scale * mix(fat(f, i), 1.0, min(lead[j], 6) / 6.0) * LEAD_CORE[front] * TRAIL_CORE[back]
        }
        val neck = 1 + .55 * smooth(.08, .45, n[o + Knot.AGE]) * neckWave(n[o + Knot.BORN], i)
        return n[o + Knot.R] * scale * neck * mix(.35, 1.0, smooth(0.0, .07, n[o + Knot.AGE])) * LEAD_FIBRE[front] * LEAD_FIBRE[back]
    }

    private fun strand(f: VomitFace, i: Int) {
        val size = f.size
        val n = f.knots
        val isCore = i < Strand.CORE
        val place = f.strands[i * Strand.STRIDE + Strand.PLACE]
        val count = f.alive[i]
        for (j in count - 1 downTo 0) {
            lead[j] = if (j < count - 1 && n[f.knot(i, j) + Knot.LINK] != 0.0) lead[j + 1] + 1 else 0
        }
        for (j in 0 until count) {
            trail[j] = if (j == 0) (if (f.run[i] > 0) 99 else 0) else if (n[f.knot(i, j - 1) + Knot.LINK] != 0.0) trail[j - 1] + 1 else 0
        }
        for (j in 0 until count - 1) {
            val o = f.knot(i, j)
            if (n[o + Knot.LINK] == 0.0) continue
            val p = f.knot(i, j + 1) // старше
            val age = n[o + Knot.AGE]
            advance(f, o)
            val x = at[0]
            val y = at[1]
            val z = at[2]
            project(f, x, y, z, a)
            advance(f, p)
            project(f, at[0], at[1], at[2], b)
            val long = length(x - at[0], y - at[1], z - at[2])
            // объём сохраняется: длиннее — значит, тоньше; пелена на лету чуть пухнет
            val stretched = sqrt(n[o + Knot.LENGTH] / max(long, .1))
            val thick = if (isCore) {
                clamp(stretched, .82, 1.25) * (1 + (if (abs(place) < .5) 1.7 else 1.3) * age * smooth(.010, .024, n[o + Knot.R] / size))
            } else clamp(stretched, .3, 1.4)
            val end = 1 - smooth(.55, VomitStream.MAX_AGE, age) * .75
            val r0 = radius(f, i, j, o, thick * a[2] * end)
            val r1 = radius(f, i, j + 1, p, thick * b[2] * end)
            val born = n[o + Knot.BORN]
            val amp = if (isCore) mix(1.0, .30 + .95 * smooth(.25, .75, noise(born * 13, place * 2.6 + 20)), smooth(.12, .55, age)) else 1.0
            segment(
                f, a[0], a[1], b[0], b[1], r0, r1, born, n[p + Knot.BORN], place, n[o + Knot.COLOR], amp, SEGMENT, 0.0, if (isCore) 1.0 else .12,
            )
            if (lead[j + 1] == 0 && trail[j + 1] > 3) { // капля на кончике
                val r = end * if (isCore) n[p + Knot.R] * b[2] * 1.15 * fat(f, i) else min(n[p + Knot.R] * thick * b[2] * 1.1, size * .0135)
                if (r > size * .003) blob(f, b, r, n[p + Knot.BORN], place, n[p + Knot.COLOR], if (isCore) .5 else .06)
            }
        }
        if (isCore) for (j in 0 until count) beads(f, f.knot(i, j), j, place)
    }

    private fun blob(f: VomitFace, p: Floats, r: Double, born: Double, place: Double, color: Double, share: Double, kind: Int = BLOB, seed: Double = 0.0) =
        segment(f, p[0], p[1], p[0], p[1], r, 0.0, born, 0.0, place, color, 1.0, kind, seed, share)

    /** Бусины на оторванном верхнем краю пелены, комки и еда в ней. */
    private fun beads(f: VomitFace, o: Int, j: Int, place: Double) {
        val n = f.knots
        val age = n[o + Knot.AGE]
        val color = n[o + Knot.COLOR]
        val random = n[o + Knot.RANDOM]
        val born = n[o + Knot.BORN]
        advance(f, o)
        project(f, at[0], at[1], at[2], a)
        if (trail[j] == 0 && lead[j] > 4 && age < .6) blob(f, a, n[o + Knot.R] * a[2] * (.65 + .5 * random), born, place, color, .5)
        if (n[o + Knot.LUMP] != 0.0) {
            val r = n[o + Knot.LUMP] * a[2] * smooth(-.04, .16, age) * (1 - smooth(.6, VomitStream.MAX_AGE, age))
            if (r > 1) blob(f, a, r, born, place, color, 1.0, LUMP, random)
        } else if (n[o + Knot.FOOD] != 0.0 && age > .03 && now > VomitTimeline.READY) {
            val r = f.size * (.0125 + .0095 * random) * a[2] * smooth(.02, .10, age)
            drop(f, a[0], a[1], n[o + Knot.VX] * .001, n[o + Knot.VY] * .001, r, 0.0, random, 1 - smooth(.70, .78, age), n[o + Knot.FOOD])
        }
    }

    // ---------- рот

    /** Точка раскрытого рта: [across] и [down] в высотах лица. */
    private fun atMouth(f: VomitFace, across: Double, down: Double, out: Floats) {
        out[0] = f.x + (f.axisX * across - f.axisY * down) * f.size
        out[1] = f.y + (f.axisY * across + f.axisX * down) * f.size
    }

    /** Жидкость поднимается из горла к губе. Возраст у неё отрицательный, поэтому узор течения без шва переходит в пелену. */
    private fun throat(f: VomitFace, t: Double) {
        val top = f.height(FaceMesh.LIP_TOP)
        val low = f.lipLow
        val flood = smooth(.12, .7, VomitTimeline.sheet(t))
        val hang = VomitTimeline.bulge(t)
        val fill = max(flood, .92 * VomitTimeline.rise(t))
        if (fill <= (if (flood > .02) .02 else .12)) return
        val narrow = mix(.70, 1.0, flood)
        for (i in 0 until 6) {
            val n1 = noise(t * 3.4, i * 7 + f.slot)
            val n2 = noise(t * 4.6 + 9, i * 5)
            val s = (i - 2.5) / 2.75 + .22 * (n2 - .5)
            val across = s * f.mouth * narrow
            val up = 1 - fill * (.80 + .14 * (n1 - .5)) * (1 - .25 * s * s)
            val r = f.size * .0285 * (1 + .6 * (n2 - .5)) * sqrt(fill)
            atMouth(f, across * .78, mix(top * (1 - .8 * s * s), low, up), a)
            atMouth(f, across * .82, low - .004 - .012 * (1 - s * s) + hang * .078 * (1 - s * s) * (.35 + 1.1 * n1), b)
            segment(
                f, a[0], a[1], b[0], b[1], r * .85, r * (1 + .45 * hang * (n2 - .2)), t + .11, t,
                s, vomitTint(isStriped, s, t, 1.0), f.shown, SEGMENT, 0.0, 1.0,
            )
        }
    }

    /** Мокрые нитки между губ, когда волна стихает. */
    private fun lips(f: VomitFace, t: Double) {
        val top = f.height(FaceMesh.LIP_TOP)
        val low = f.lipLow
        for (k in 0 until LIPS.size / 5) {
            val e = t - LIPS[k * 5] - .02 * f.slot
            val s = LIPS[k * 5 + 1]
            val life = LIPS[k * 5 + 2]
            if (e < 0 || e > life) continue
            val across = s * f.mouth * .8
            val y0 = mix(top, 0.0, s * s * .8) - .006
            val y1 = mix(low, 0.0, s * s * .8) + .004
            val open = smooth(.55, 1.0, e / life)
            val w = f.size * .0072 * LIPS[k * 5 + 4] * (1 - .45 * e / life)
            val tilt = LIPS[k * 5 + 3] * f.mouth
            val bow = .016 * sin(t * 6 + k * 2) + s * .02
            for (j in 0 until 6) {
                val u0 = j / 6.0
                val u1 = (j + 1) / 6.0
                val r0 = lipRadius(w, open, u0)
                val r1 = lipRadius(w, open, u1)
                if (max(r0, r1) < f.size * .0008) continue
                atMouth(f, across + tilt * u0 + bow * sin(PI * u0), mix(y0, y1, u0), a)
                atMouth(f, across + tilt * u1 + bow * sin(PI * u1), mix(y0, y1, u1), b)
                segment(f, a[0], a[1], b[0], b[1], r0, r1, 0.0, 0.0, s, if (isStriped) .5 + .47 * s else .4, f.shown, SEGMENT, 0.0, THREAD)
            }
        }
    }

    /** Нитка рвётся около середины. */
    private fun lipRadius(w: Double, open: Double, u: Double): Double {
        val side = 2 * u - 1
        return w * (.42 + .9 * side * side) * (1 - smooth(0.0, .25, open * .75 - abs(u - .55)))
    }

    // ---------- нитки слюны и капли

    private fun droolRadius(d: Floats, o: Int, j: Int, t: Double): Double {
        val h = j.toDouble() / (Drool.POINTS - 1)
        val cut = d[o + Drool.CUT].toInt()
        val after = t - d[o + Drool.CUT_AT]
        var k = mix(.92, .46, smooth(0.0, .5, h))
        if (cut != 0) k *= if (j >= cut) 1 - smooth(0.0, .2, after) else 1 - smooth(.05, .42, after)
        k *= 1 + .3 * sin(j * 2.3 + d[o + Drool.SEED]) * smooth(.2, .5, h)
        return k * smooth(0.0, .25, t - d[o + Drool.AT])
    }

    private fun drool(f: VomitFace, i: Int, t: Double) {
        val d = f.drools
        val p = f.droolPoints
        val o = i * Drool.STRIDE
        if (d[o + Drool.IS_LIVE] == 0.0 || d[o + Drool.IS_DEAD] != 0.0) return
        val first = i * Drool.POINTS * 4
        val cut = d[o + Drool.CUT].toInt()
        val after = t - d[o + Drool.CUT_AT]
        val radius = f.size * d[o + Drool.R]
        val place = d[o + Drool.PLACE]
        val color = d[o + Drool.COLOR]
        val e = ahead / VomitScene.STEP
        var x0 = 0.0
        var y0 = 0.0
        var r0 = 0.0
        // предпоследняя точка к концу цикла
        var px = 0.0
        var py = 0.0
        for (j in 0 until Drool.POINTS) {
            val q = first + j * 4
            val x = p[q] + (p[q] - p[q + 2]) * e
            val y = p[q + 1] + (p[q + 1] - p[q + 3]) * e
            val r = radius * droolRadius(d, o, j, t)
            val isTorn = cut != 0 && (j == cut || (j > cut && after > .2))
            if (j > 0 && !isTorn) segment(f, x0, y0, x, y, r0, r, 0.0, 0.0, place, color, f.shown, SEGMENT, 0.0, THREAD)
            if (cut != 0 && j == cut - 1) { // бусина на оборванном конце
                val bead = radius * .8 * (1 - smooth(.05, .42, after))
                if (bead > .3) segment(f, x, y, x, y, bead, 0.0, 0.0, 0.0, place, color, f.shown, BLOB, 0.0, THREAD)
            }
            px = x0
            py = y0
            x0 = x
            y0 = y
            r0 = r
        }
        if (cut != 0) return
        val grow = smooth(.05, .5, t - d[o + Drool.AT]) // тяжёлая капля на конце
        segment(
            f, px * .4 + x0 * .6, py * .4 + y0 * .6, x0, y0 + radius * .5, radius * .8 * grow, radius * 1.75 * grow, 0.0, 0.0,
            place, color, 1.1 * f.shown, SEGMENT, 0.0, THREAD,
        )
    }

    private fun flying(faces: Array<VomitFace>, spray: VomitSpray, t: Double) {
        val visible = VomitTimeline.fade(t)
        val beads = spray.beads
        for (i in 0 until spray.count) {
            val o = i * Bead.STRIDE
            val f = faces[beads[o + Bead.FACE].toInt()]
            val size = f.size
            val vx = beads[o + Bead.VX]
            val vy = beads[o + Bead.VY]
            val color = beads[o + Bead.COLOR]
            val seed = beads[o + Bead.SEED]
            project(f, beads[o + Bead.X] + vx * ahead, beads[o + Bead.Y] + vy * ahead, beads[o + Bead.Z] + beads[o + Bead.VZ] * ahead, a)
            val r = beads[o + Bead.R] * a[2]
            if (beads[o + Bead.IS_LAST] != 0.0) {
                drop(f, a[0], a[1], vx * .004, vy * .004, r, color, seed, 1 - smooth(4.8, 4.95, t), 0.0)
                continue
            }
            val stretch = .0075 * clamp(size * .0065 / r, .45, 1.3)
            val dx = vx * stretch
            val dy = vy * stretch
            if (r > size * .0115) { // крупная — уже часть жидкости
                segment(f, a[0] - dx * 1.2, a[1] - dy * 1.2, a[0], a[1], r * .5, r * .92, 0.0, 0.0, color * 2 - 1, color, 1.0, SEGMENT, 0.0, THREAD)
                continue
            }
            val alpha = smooth(.02, .07, beads[o + Bead.AGE]) * clamp(r / 1.5, .3, 1.0) * mix(1.0, .65, clamp(length(dx, dy) / r / 7, 0.0, 1.0))
            drop(f, a[0], a[1], dx, dy, max(r, 1.0), color, seed, alpha * visible, 0.0)
        }
    }

    private companion object {
        const val SEGMENT = 0
        const val BLOB = 1
        const val LUMP = 2

        /** Доля струи у ниток и капель: узора течения на них нет. */
        const val THREAD = .004

        // радиус по числу узлов до конца куска
        val LEAD_CORE = doubleArrayOf(1.0, 1.30, 1.36, 1.26, 1.12, 1.0)
        val TRAIL_CORE = doubleArrayOf(.78, 1.0, 1.06, 1.04, 1.0, 1.0)
        val LEAD_FIBRE = doubleArrayOf(.45, .62, .78, .90, .97, 1.0)

        /** Нитки между губ, по пять чисел: начало, место, жизнь, наклон, толщина. */
        val LIPS = doubleArrayOf(
            1.06, -.60, .40, .34, 1.25,
            1.17, -.22, .22, -.10, .55,
            1.12, .64, .27, -.22, .8,
            2.02, -.12, .32, -.20, 1.0,
            2.08, .55, .24, .10, .7,
            2.0, -.70, .20, .06, .8,
            2.94, -.42, .66, .22, .8,
            3.0, .30, .92, -.10, 1.2,
            2.98, .66, .44, .04, .7,
        )
    }
}
