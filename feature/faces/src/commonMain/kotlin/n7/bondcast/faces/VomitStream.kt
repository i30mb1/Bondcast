package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Цвет вылетающей жидкости. @param s место поперёк рта. @param layer номер слоя. */
internal fun vomitTint(isStriped: Boolean, s: Double, t: Double, layer: Double): Double =
    if (isStriped) .5 + .47 * s
    else clamp(.50 + 1.0 * (noise(t * 1.7, layer * 7.7) - .5) + .5 * (noise(t * 1.1, 5) - .5), .05, .75)

/** Нить утоньшается волной: здесь же она и рвётся. */
internal fun neckWave(born: Double, strand: Int): Double = sin(born * 46 + strand * 2.1 + 3 * noise(born * 5, strand))

/** Струя изо рта: пряди из узлов, которые летят сами, но увлекают друг друга через грубую сетку скоростей. */
internal class VomitStream(private val spray: VomitSpray, private val isStriped: Boolean, private val isLight: Boolean) {

    /** Масса и скорость жидкости в клетке. */
    private val grid = Floats(GRID_W * GRID_H * 3)

    /** Середина струи в каждом ряду сетки. */
    private val rows = Floats(GRID_H)

    // ---------- рождение

    /** Брызги в начале каждой волны. */
    private fun burst(f: VomitFace, t: Double, x: Double, y: Double, isCrowd: Boolean) {
        val size = f.size
        for (g in VomitTimeline.GUSH.indices) {
            val e = t - VomitTimeline.GUSH[g]
            if (e < 0 || e > .16) continue
            val amount = VomitTimeline.GUSH_SIZE[g] * (if (isCrowd) .7 else 1.0)
            for (i in 0 until 2) {
                if (f.random() >= .52 * amount * (1 - e * 3.5)) continue
                val angle = (f.random() + f.random() - 1) * 1.15 + .55 * (hash(g * 7 + 3, f.slot * 5 + floor(e * 24).toInt()) - .5)
                val s = clamp(angle * .8, -1.0, 1.0)
                val speed = size * (1.3 + 4.2 * f.random().pow(1.6)) * (1 - e * 2.2)
                val q = s * f.mouth * .7 * size
                val side = speed * sin(angle) * .62
                val down = speed * (-.02 + .50 * f.random())
                val n = 2 + floor(f.random() * 4).toInt()
                spray.cluster(
                    f, x + f.axisX * q, y + f.axisY * q + size * .012, -size * .05,
                    f.axisX * side + f.normalX * speed * .60, f.axisY * side + down, -f.normalZ * speed * .75,
                    n, .021, vomitTint(isStriped, s, t, g + s * 3), 1.0,
                )
            }
        }
    }

    /**
     * По новому узлу на каждую прядь, которая сейчас течёт.
     *
     * @param part какая часть видеокадра уже прошла
     * @param isCrowd лиц несколько: каждому прядей меньше
     */
    fun emit(f: VomitFace, t: Double, part: Double, isCrowd: Boolean) {
        val size = f.size
        val n = f.knots
        val st = f.strands
        val g = VomitTimeline.gush(t)
        val x = mix(f.lastX, f.x, part)
        val y = mix(f.lastY, f.y, part)
        val top = f.height(FaceMesh.LIP_TOP) * .8
        val low = f.height(FaceMesh.LIP_BOTTOM) - .004
        burst(f, t, x, y, isCrowd)
        val total = if (isLight) (if (isCrowd) STRANDS_LEAST else STRANDS_LESS) else if (isCrowd) STRANDS_LESS else Strand.COUNT
        val pulse = noise(t * 6.1, f.slot * 13 + 2)
        val sway = noise(t * 1.9, f.slot * 9 + 3) - .5
        var push = 0.0
        for (start in VomitTimeline.GUSH) push = max(push, bump(t, start - .02, start + .01, start + .12, start + .34))
        // первая жидкость самая быстрая: никто её не догоняет и не закручивает
        val strong = max(g, push * .95)
        for (i in 0 until total) {
            val c = i * Strand.STRIDE
            val isCore = i < Strand.CORE
            val place = st[c + Strand.PLACE]
            val seed = st[c + Strand.SEED]
            val own = t - st[c + Strand.DELAY]
            var amount: Double
            if (isCore) {
                val p = VomitTimeline.sheet(own)
                val late = if (VomitTimeline.sheet(own + .03) < p) st[c + Strand.LATE] else 0.0
                amount = p * smooth(late - .02, late + .45, p) * (.78 + .42 * noise(t * 9.5, place * 1.3 + f.slot * 9))
                if (abs(place) >= .4) amount *= smooth(.10, .32, noise(t * 3.1, place * 1.6 + 7) + g * .45)
            } else {
                amount = VomitTimeline.flow(own) * smooth(.30, .56, noise(t * 3.3, seed) + g * .33 + push * .15 - abs(place) * .10) *
                    (.45 + .9 * noise(t * 7.3, seed * 1.7))
            }
            if (amount < .07) {
                f.run[i] = 0
                continue
            }
            // откуда выходит изо рта
            val s = clamp(place + (if (isCore) .16 else .34) * (noise(t * 2.3, seed) - .5), -1.05, 1.05)
            val a = s * f.mouth * .74
            val b = mix(top, low, mix(.50 + .40 * st[c + Strand.LAYER], .95, 1 - smooth(.15, .55, g))) * (1 - .45 * s * s)
            // скорость вдоль нормали лица, вбок и вниз, высот лица в секунду
            val slow = noise(t * 2.4, seed * .13 + f.slot)
            var speed: Double
            val fan: Double
            val turn: Double
            val dive: Double
            if (isCore) {
                speed = .72 + .50 * pulse + .32 * noise(t * 5.7, place * .9 + 31)
                fan = .20 + .42 * strong
                turn = (noise(t * 5.1 + 9, place * .8 + 60) - .5) * .20
                dive = .80 + .45 * noise(place * 2.2 + 5, t * 1.3 + f.slot * 3)
            } else {
                speed = .55 + .42 * slow + .42 * pulse + .44 * noise(t * 5.7, seed * 1.9)
                fan = .16 + (.42 + .40 * st[c + Strand.WILD]) * strong
                turn = (noise(t * 5.1 + 9, seed * 2.3) - .5) * .62
                dive = 1.0
            }
            speed *= (1 + .75 * push) * (.62 + 1.25 * strong)
            val side0 = s * fan + turn * (.6 + .4 * strong) + sway * .55
            val down0 = (1 + 1.5 * push) * dive * (.12 + .26 * strong + .26 * st[c + Strand.LAYER] + .26 * (pulse - .5))
            val old = f.knot(i, 0)
            val run = ++f.run[i]
            f.head[i] = (f.head[i] + 1) % Knot.COUNT
            f.alive[i] = min(Knot.COUNT, f.alive[i] + 1)
            val o = f.knot(i, 0)
            // соседи выходят почти в одну сторону и никогда не быстрее той жидкости, что впереди
            val follow = if (run > 1) 1 - exp(-VomitScene.STEP / (if (run < 9) .09 else .04)) else 1.0
            st[c + Strand.SPEED] += (speed - st[c + Strand.SPEED]) * follow
            st[c + Strand.SIDE] += (side0 - st[c + Strand.SIDE]) * follow
            st[c + Strand.DOWN] += (down0 - st[c + Strand.DOWN]) * follow
            if (run in 2..15) st[c + Strand.DOWN] = min(st[c + Strand.DOWN], n[old + Knot.VY] / size - f.axisY * st[c + Strand.SIDE])
            val sp = size * st[c + Strand.SPEED]
            val side = size * st[c + Strand.SIDE]
            val down = size * st[c + Strand.DOWN]
            n[o + Knot.X] = x + (f.axisX * a - f.axisY * b) * size
            n[o + Knot.Y] = y + (f.axisY * a + f.axisX * b) * size
            n[o + Knot.Z] = -size * .05
            n[o + Knot.VX] = f.axisX * side + f.normalX * sp * .75
            n[o + Knot.VY] = f.axisY * side + down
            n[o + Knot.VZ] = -f.normalZ * sp * 1.1
            var r = size * st[c + Strand.SIZE_K] * (.72 + .55 * noise(t * 8, seed * 3))
            r *= if (isCore) .0345 * min(amount, 1.2).pow(.95) * mix(.6, 1.0, smooth(0.0, 4.0, run.toDouble()))
            else .0195 * min(amount, 1.2).pow(.5) * mix(.16, 1.0, smooth(0.0, st[c + Strand.TAPER], run.toDouble()))
            n[o + Knot.R] = r
            n[o + Knot.LENGTH] = length(n[o + Knot.VX], n[o + Knot.VY], n[o + Knot.VZ]) * VomitScene.STEP
            n[o + Knot.BORN] = t
            n[o + Knot.AGE] = 0.0
            n[o + Knot.COLOR] = vomitTint(isStriped, s, t, (if (isCore) i % 3 else i).toDouble())
            n[o + Knot.LINK] = if (run > 1) 1.0 else 0.0
            n[o + Knot.RANDOM] = f.random()
            n[o + Knot.LUMP] = 0.0
            n[o + Knot.FOOD] = 0.0
            if (isCore && g > .45 && t > f.nextLump && f.random() < .3) {
                f.nextLump = t + .045 + .05 * f.random()
                n[o + Knot.LUMP] = size * (.034 + .034 * f.random())
            } else if (isCore && g > .35 && abs(s) < .85 && t > f.nextFood && f.random() < .3) {
                f.nextFood = t + .022 + .035 * f.random()
                n[o + Knot.FOOD] = 1 + floor(f.random() * 2.999)
            }
            if (!isCore && f.random() < .020 * g) {
                spray.cluster(
                    f, n[o + Knot.X], n[o + Knot.Y], n[o + Knot.Z],
                    n[o + Knot.VX] * 1.1 + s * size * .25, n[o + Knot.VY], n[o + Knot.VZ] * 1.1,
                    2 + floor(f.random() * 3).toInt(), .011, n[o + Knot.COLOR], 1.0,
                )
            }
        }
    }

    // ---------- движение

    /** @param t время шага. @param bottom низ кадра. */
    fun step(f: VomitFace, t: Double, dt: Double, bottom: Double) {
        val cell = f.size * .075
        val left = f.x - GRID_W * cell / 2
        val top = f.y - cell * 3
        gather(f, cell, left, top)
        for (i in 0 until Strand.COUNT) for (j in 0 until f.alive[i]) push(f, f.knot(i, j), i < Strand.CORE, t, dt, cell, left, top)
        straighten(f)
        for (i in 0 until Strand.COUNT) tear(f, i, t, bottom)
    }

    /** Узлы складывают в сетку массу и движение: из-за неё соседние пряди летят одной жидкостью. */
    private fun gather(f: VomitFace, cell: Double, left: Double, top: Double) {
        val n = f.knots
        val grid = grid
        grid.clear()
        for (i in 0 until Strand.COUNT) for (j in 0 until f.alive[i]) {
            val o = f.knot(i, j)
            val u = (n[o + Knot.X] - left) / cell - .5
            val v = (n[o + Knot.Y] - top) / cell - .5
            val a = floor(u).toInt()
            val b = floor(v).toInt()
            if (a < 0 || b < 0 || a >= GRID_W - 1 || b >= GRID_H - 1) continue
            for (k in 0 until 4) {
                val kx = k and 1
                val ky = k shr 1
                val w = (if (kx != 0) u - a else 1 - u + a) * (if (ky != 0) v - b else 1 - v + b)
                val c = ((b + ky) * GRID_W + a + kx) * 3
                grid[c] += w
                grid[c + 1] += w * n[o + Knot.VX]
                grid[c + 2] += w * n[o + Knot.VY]
            }
        }
        for (j in 0 until GRID_H) {
            var mass = 0.0
            var at = 0.0
            for (i in 0 until GRID_W) {
                val w = grid[(j * GRID_W + i) * 3]
                mass += w
                at += w * i
            }
            rows[j] = if (mass > .5) left + (at / mass + .5) * cell else NO_ROW
        }
        for (c in 0 until grid.size step 3) {
            if (grid[c] <= 1e-4) continue
            grid[c + 1] /= grid[c]
            grid[c + 2] /= grid[c]
        }
    }

    private fun push(f: VomitFace, o: Int, isCore: Boolean, t: Double, dt: Double, cell: Double, left: Double, top: Double) {
        val n = f.knots
        val grid = grid
        val size = f.size
        val age = n[o + Knot.AGE]
        val a = floor((n[o + Knot.X] - left) / cell - .5).toInt()
        val b = floor((n[o + Knot.Y] - top) / cell - .5).toInt()
        if (a > 0 && b > 0 && a < GRID_W - 2 && b < GRID_H - 2) {
            val c = (b * GRID_W + a) * 3
            val d = c + GRID_W * 3
            val m0 = grid[c]
            val m1 = grid[c + 3]
            val m2 = grid[d]
            val m3 = grid[d + 3]
            val m = m0 + m1 + m2 + m3
            if (m > .01) {
                val mx = (m0 * grid[c + 1] + m1 * grid[c + 4] + m2 * grid[d + 1] + m3 * grid[d + 4]) / m
                val my = (m0 * grid[c + 2] + m1 * grid[c + 5] + m2 * grid[d + 2] + m3 * grid[d + 5]) / m
                n[o + Knot.VX] += (mx - n[o + Knot.VX]) * (1 - exp(-dt * (if (isCore) 6.0 else 2.4)))
                n[o + Knot.VY] += (my - n[o + Knot.VY]) * (1 - exp(-dt * 2.4))
                // тянет туда, где жидкости больше
                if (age > .1) n[o + Knot.VX] += (m1 + m3 - m0 - m2) / m * size * (if (isCore) .12 else .40) * dt
            }
            if (isCore && rows[b] > NO_ROW / 10) n[o + Knot.VX] += (rows[b] - n[o + Knot.X]) * (1.5 + 7 * smooth(.12, .45, age)) * dt
        }
        val wobble = smooth(.05, .5, age) * size * (if (isCore) 9 else 15) * dt
        val sx = n[o + Knot.X] / size * 5.5
        val sy = n[o + Knot.Y] / size * 3.6 - t * 3.0
        n[o + Knot.VX] += (noise(sx, sy + 40) - noise(sx + 9.3, sy + 11)) * wobble
        n[o + Knot.VY] += (noise(sx + 5, sy) - .5) * wobble * .6 + size * 5.2 * dt
        // за головой жидкость идёт только отчасти
        val hold = mix(1.0, .5, smooth(.0, .35, age)) * dt
        n[o + Knot.X] += n[o + Knot.VX] * dt + f.speedX * hold
        n[o + Knot.Y] += n[o + Knot.VY] * dt + f.speedY * hold
        n[o + Knot.Z] += n[o + Knot.VZ] * dt
        n[o + Knot.AGE] += dt
    }

    /** Поверхностное натяжение вдоль пряди. */
    private fun straighten(f: VomitFace) {
        val n = f.knots
        for (i in 0 until Strand.COUNT) for (j in 1 until f.alive[i] - 1) {
            val a = f.knot(i, j - 1)
            val o = f.knot(i, j)
            val b = f.knot(i, j + 1)
            if (n[a + Knot.LINK] == 0.0 || n[o + Knot.LINK] == 0.0) continue
            n[o + Knot.X] += ((n[a + Knot.X] + n[b + Knot.X]) * .5 - n[o + Knot.X]) * .25
            n[o + Knot.Y] += ((n[a + Knot.Y] + n[b + Knot.Y]) * .5 - n[o + Knot.Y]) * .08
            n[o + Knot.VX] += ((n[a + Knot.VX] + n[b + Knot.VX]) * .5 - n[o + Knot.VX]) * .18
        }
    }

    /** Прядь истончилась — рвётся, и каждый разрыв бросает стайку капель. */
    private fun tear(f: VomitFace, i: Int, t: Double, bottom: Double) {
        val size = f.size
        val n = f.knots
        val isCore = i < Strand.CORE
        val isMiddle = isCore && abs(f.strands[i * Strand.STRIDE + Strand.PLACE]) < .4
        while (f.alive[i] > 0) {
            val o = f.knot(i, f.alive[i] - 1)
            if (n[o + Knot.AGE] <= MAX_AGE && n[o + Knot.Y] <= bottom + size * .3) break
            f.alive[i]--
        }
        for (j in 0 until f.alive[i] - 1) {
            val o = f.knot(i, j)
            if (n[o + Knot.LINK] == 0.0) continue
            val p = f.knot(i, j + 1) // старше
            val age = n[o + Knot.AGE]
            val dx = n[p + Knot.X] - n[o + Knot.X]
            val dy = n[p + Knot.Y] - n[o + Knot.Y]
            val long3 = length(dx, dy, n[p + Knot.Z] - n[o + Knot.Z])
            val long2 = length(dx, dy)
            val r = n[o + Knot.R] * sqrt(n[o + Knot.LENGTH] / max(long3, .1))
            val limit = size * .0034 * (.6 + 1.2 * n[o + Knot.RANDOM]) +
                size * .011 * smooth(.25, .7, age) * n[o + Knot.RANDOM] * (if (isMiddle) .3 else 1.0)
            val isThin = r < limit && age > .06
            // сложилась назад или согнулась слишком круто
            var isCurled = false
            if (long2 > size * .003) {
                isCurled = dx * (n[o + Knot.VX] + n[p + Knot.VX]) + dy * (n[o + Knot.VY] + n[p + Knot.VY]) < 0
                if (j > 0) {
                    val q = f.knot(i, j - 1) // новее
                    val ux = n[o + Knot.X] - n[q + Knot.X]
                    val uy = n[o + Knot.Y] - n[q + Knot.Y]
                    val ul = length(ux, uy)
                    if (n[q + Knot.LINK] != 0.0 && ul > size * .003 && dx * ux + dy * uy < .64 * long2 * ul) isCurled = true
                }
            }
            val isNeck = !isCore && neckWave(n[o + Knot.BORN], i) < -.8 && age > .16 + .40 * f.strands[i * Strand.STRIDE + Strand.LAYER]
            val isAcross = age > .06 && abs(dx) > size * .030 && abs(dx) > 1.3 * abs(dy)
            if (!isThin && !isCurled && !isNeck && !isAcross) continue
            n[o + Knot.LINK] = 0.0
            if (f.random() < .09 + .13 * VomitTimeline.gush(t)) {
                spray.cluster(
                    f, n[o + Knot.X], n[o + Knot.Y], n[o + Knot.Z], n[o + Knot.VX], n[o + Knot.VY], n[o + Knot.VZ],
                    1 + floor(f.random() * 4).toInt(), .011, n[o + Knot.COLOR], .8,
                )
            }
        }
    }

    companion object {
        /** Столько живёт узел. */
        const val MAX_AGE = .79

        /** Прядей на лицо в лёгком виде или когда лиц несколько, и когда сошлось то и другое. */
        private const val STRANDS_LESS = 15
        private const val STRANDS_LEAST = 12
        private const val GRID_W = 28
        private const val GRID_H = 40
        private const val NO_ROW = -1e9
    }
}
