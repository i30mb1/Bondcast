package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Жидкость: капли складываются в поле высот, и близкие сливаются в одну блестящую массу. Считает процессор на мелкой сетке
 * (длинная сторона кадра — [LONG_SIDE] клеток), в полный кадр картинку растягивает холст. Работает только там, где есть капли.
 *
 * Своя, а не шейдер: одинакова на обеих платформах и рисует в свёрнутом приложении iPhone, где видеокарта запрещена.
 */
internal class LiquidField(private val ink: Ink, frameWidth: Int, frameHeight: Int) {

    val cell: Float = max(frameWidth, frameHeight) / LONG_SIDE.toFloat()
    val width: Int = (frameWidth / cell).toInt()
    val height: Int = (frameHeight / cell).toInt()

    private val mass = FloatArray(width * height)
    private val level = FloatArray(width * height)
    private val isStriped = ink.stripes.isNotEmpty()
    private val isFire = ink.isFire
    private val tint = if (isStriped || isFire) Array(if (isFire) 1 else 3) { FloatArray(width * height) } else emptyArray()

    /** Занятая часть сетки в клетках; правая и нижняя границы не входят. */
    var left = 0; private set
    var top = 0; private set
    var right = 0; private set
    var bottom = 0; private set
    val isEmpty: Boolean get() = right <= left || bottom <= top

    init { forget() }

    fun clear() {
        if (!isEmpty) {
            for (y in top until bottom) {
                val from = y * width + left
                val to = y * width + right
                mass.fill(0f, from, to)
                tint.forEach { it.fill(0f, from, to) }
            }
        }
        forget()
    }

    private fun forget() {
        left = width; top = height; right = 0; bottom = 0
    }

    /**
     * Капля в пикселях кадра.
     *
     * @param stripe какой полосой красить
     * @param heat для огня: 1 — только вылетел, 0 — остыл
     */
    fun drop(x: Float, y: Float, radius: Float, stripe: Int = 0, heat: Float = 1f) {
        val cx = x / cell
        val cy = y / cell
        val r = max(radius * REACH / cell, MIN_CELLS)
        val x0 = max(0, (cx - r).toInt())
        val x1 = min(width - 1, (cx + r).toInt() + 1)
        val y0 = max(0, (cy - r).toInt())
        val y1 = min(height - 1, (cy + r).toInt() + 1)
        if (x0 > x1 || y0 > y1) return
        val k = 1 / (r * r)
        val color = if (isStriped) ink.stripes[stripe % ink.stripes.size] else 0
        val red = (color shr 16 and 0xFF).toFloat()
        val green = (color shr 8 and 0xFF).toFloat()
        val blue = (color and 0xFF).toFloat()
        for (j in y0..y1) {
            val dy = (j - cy) * (j - cy)
            var n = j * width + x0
            for (i in x0..x1) {
                val d = ((i - cx) * (i - cx) + dy) * k
                if (d < 1) {
                    val v = (1 - d) * (1 - d)
                    mass[n] += v
                    if (isFire) {
                        tint[0][n] += v * heat
                    } else if (isStriped) {
                        tint[0][n] += v * red
                        tint[1][n] += v * green
                        tint[2][n] += v * blue
                    }
                }
                n++
            }
        }
        // запас под тень и под соседей, по которым считается наклон
        left = min(left, max(0, x0 - 1))
        top = min(top, max(0, y0 - 1))
        right = max(right, min(width, x1 + 1 + SHADOW))
        bottom = max(bottom, min(height, y1 + 1 + SHADOW))
    }

    /** Нарисовать клетки начиная с ([fromX], [fromY]) в [out] шириной [outWidth]: ARGB с предумноженной альфой. */
    fun paint(out: IntArray, outWidth: Int, outHeight: Int, fromX: Int, fromY: Int) {
        if (ink.isFire) return paintFire(out, outWidth, outHeight, fromX, fromY)
        for (j in top until bottom) for (n in j * width + left until j * width + right) {
            level[n] = height(mass[n])
        }
        var ar = (ink.light shr 16 and 0xFF).toFloat()
        var ag = (ink.light shr 8 and 0xFF).toFloat()
        var ab = (ink.light and 0xFF).toFloat()
        var br = (ink.dark shr 16 and 0xFF).toFloat()
        var bg = (ink.dark shr 8 and 0xFF).toFloat()
        var bb = (ink.dark and 0xFF).toFloat()
        for (y in 0 until outHeight) {
            val j = fromY + y
            var o = y * outWidth
            for (x in 0 until outWidth) {
                val i = fromX + x
                if (i < left || i >= right || j < top || j >= bottom) { out[o++] = 0; continue }
                val n = j * width + i
                val v = mass[n]
                val alpha = min(1f, (v - EDGE) * SHARPNESS)
                if (alpha <= 0) {
                    // тень под краем
                    val above = if (j >= SHADOW && i >= SHADOW - 1) mass[n - SHADOW * width - SHADOW + 1] else 0f
                    out[o++] = (min(1f, max(0f, (above - EDGE) * SHARPNESS)) * SHADOW_ALPHA).toInt() shl 24
                    continue
                }
                val here = level[n]
                var nx = ((if (i > left) level[n - 1] else here) - (if (i < right - 1) level[n + 1] else here)) * SLOPE
                var ny = ((if (j > top) level[n - width] else here) - (if (j < bottom - 1) level[n + width] else here)) * SLOPE
                val z = 1 / sqrt(nx * nx + ny * ny + 1)
                nx *= z
                ny *= z
                val light = nx * -.5f + ny * -.62f + z * .6f
                val shine = pow38(max(0f, nx * -.32f + ny * -.42f + z * .85f)) * 230
                val m = min(1f, max(0f, .18f + light * .95f))
                if (isStriped) {
                    val w = 1 / v
                    ar = tint[0][n] * w; ag = tint[1][n] * w; ab = tint[2][n] * w
                    br = ar * .45f; bg = ag * .4f; bb = ab * .5f
                }
                val lift = max(0f, m - .8f) * 1.2f
                val a = alpha * ink.opacity
                out[o++] = pack(
                    a,
                    br + (ar - br) * m + (255 - ar) * lift + shine,
                    bg + (ag - bg) * m + (255 - ag) * lift + shine,
                    bb + (ab - bb) * m + (255 - ab) * lift + shine,
                )
            }
        }
    }

    /** Огонь: цвет — от того, давно ли вылетел, прозрачность — от густоты. Остывает от белого через жёлтый и красный в дым. */
    private fun paintFire(out: IntArray, outWidth: Int, outHeight: Int, fromX: Int, fromY: Int) {
        for (y in 0 until outHeight) {
            val j = fromY + y
            var o = y * outWidth
            for (x in 0 until outWidth) {
                val i = fromX + x
                if (i < left || i >= right || j < top || j >= bottom) { out[o++] = 0; continue }
                val n = j * width + i
                val v = mass[n]
                if (v < .04f) { out[o++] = 0; continue }
                val dense = min(1f, v / FULL_FLAME)
                // край языка холоднее середины
                val heat = tint[0][n] / v * (.35f + .65f * dense)
                out[o++] = pack(
                    dense * min(1f, .25f + heat * 2.5f),
                    255 * min(1f, .25f + heat * 1.9f),
                    255 * min(1f, max(0f, heat * 1.75f - .28f)),
                    255 * max(0f, heat * 2.6f - 1.55f),
                )
            }
        }
    }

    /** Высота поверхности. Растёт и там, где капель много: иначе середина струи вышла бы плоской наклейкой. */
    private fun height(mass: Float): Float {
        val x = mass - EDGE
        return if (x <= 0) 0f else if (x < 1) sqrt(x) else 1 + (x - 1) / (1 + (x - 1) * .22f) * .5f
    }

    private fun pack(alpha: Float, red: Float, green: Float, blue: Float): Int =
        ((alpha * 255).toInt() shl 24) or
            ((min(255f, red) * alpha).toInt() shl 16) or
            ((min(255f, green) * alpha).toInt() shl 8) or
            (min(255f, blue) * alpha).toInt()

    private fun pow38(x: Float): Float {
        val x2 = x * x
        val x4 = x2 * x2
        val x8 = x4 * x4
        val x16 = x8 * x8
        return x16 * x16 * x4 * x2
    }

    private companion object {
        const val LONG_SIDE = 320
        const val REACH = 1.7f

        /** Капля мельче клетки проваливалась бы между клетками и мигала. */
        const val MIN_CELLS = 1.6f
        const val EDGE = .36f
        const val SHARPNESS = 9f
        const val SLOPE = 3.2f
        const val SHADOW = 3
        const val SHADOW_ALPHA = 95f
        const val FULL_FLAME = 1.1f
    }
}
