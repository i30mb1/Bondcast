package n7.bondcast.faces

import kotlin.jvm.JvmInline
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Хранит Float, считает в Double — как эталоны на JS (lab/faces/shader). Разрывы струи решают пороги: посчитай здесь
 * во Float — и брызги лягут иначе, чем в одобренном виде.
 */
@JvmInline
internal value class Floats(val raw: FloatArray) {
    constructor(size: Int) : this(FloatArray(size))

    val size: Int get() = raw.size

    operator fun get(i: Int): Double = raw[i].toDouble()

    operator fun set(i: Int, value: Double) {
        raw[i] = value.toFloat()
    }

    fun clear() = raw.fill(0f)
}

internal fun clamp(x: Double, a: Double, b: Double): Double = if (x < a) a else if (x > b) b else x

internal fun mix(a: Double, b: Double, t: Double): Double = a + (b - a) * t

/** smoothstep из GLSL. */
internal fun smooth(a: Double, b: Double, x: Double): Double {
    val t = clamp((x - a) / (b - a), 0.0, 1.0)
    return t * t * (3 - 2 * t)
}

/** Поднялось между [a] и [b], опустилось между [c] и [d]. */
internal fun bump(t: Double, a: Double, b: Double, c: Double, d: Double): Double = smooth(a, b, t) * (1 - smooth(c, d, t))

internal fun length(x: Double, y: Double): Double = sqrt(x * x + y * y)

internal fun length(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)

/** Кривая Катмулла — Рома от [b] до [c]. */
internal fun curve(a: Double, b: Double, c: Double, d: Double, u: Double): Double =
    .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)

/** Делитель: ноль заменяет единицей. */
internal fun Double.orOne(): Double = if (this == 0.0) 1.0 else this

/** Число без знака из битов, доля от 2^32. */
internal fun Int.toShare(): Double = (toLong() and 0xFFFFFFFFL) / 4294967296.0

/** Целая решётка → [0, 1). */
internal fun hash(x: Int, y: Int): Double {
    var h = x * 374761393 + y * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return (h xor (h ushr 16)).toShare()
}

/** Случайные числа образцов, mulberry32. Порядок вызовов менять нельзя: от него зависит рисунок брызг и дыма. */
internal class Dice {
    var state = 0

    fun next(): Double {
        state += 0x6D2B79F5
        var x = (state xor (state ushr 15)) * (1 or state)
        x = (x + (x xor (x ushr 7)) * (61 or x)) xor x
        return (x xor (x ushr 14)).toShare()
    }
}

/** Гладкий шум по решётке. */
internal fun noise(x: Double, y: Double): Double {
    val left = floor(x)
    val top = floor(y)
    val i = left.toInt()
    val j = top.toInt()
    var u = x - left
    var v = y - top
    u = u * u * (3 - 2 * u)
    v = v * v * (3 - 2 * v)
    return mix(mix(hash(i, j), hash(i + 1, j), u), mix(hash(i, j + 1), hash(i + 1, j + 1), u), v)
}

internal fun noise(x: Double, y: Int): Double = noise(x, y.toDouble())

/** Затухающее качание после толчка: tail — с самого верха, ring — с нуля. До толчка — ноль. @param w частота, радиан в секунду. @param d как быстро гаснет. */
internal fun tail(t: Double, w: Double, d: Double): Double = if (t < 0) 0.0 else exp(-t * d) * cos(t * w)

internal fun ring(t: Double, w: Double, d: Double): Double = if (t < 0) 0.0 else exp(-t * d) * sin(t * w)

/** Ступенька с упругим перелётом. */
internal fun jump(t: Double, w: Double, d: Double): Double = if (t <= 0) 0.0 else 1 - tail(t, w, d)

/** Приехало с перелётом [k]. @param x от 0 до 1 */
internal fun overshoot(x: Double, k: Double): Double = (x - 1).let { 1 + (k + 1) * it * it * it + k * it * it }

/** Моргание: опустилось, подержалось, поднялось. */
internal fun blink(t: Double, at: Double, down: Double, hold: Double, up: Double): Double =
    smooth(at, at + down, t) * (1 - smooth(at + down + hold, at + down + hold + up, t))
