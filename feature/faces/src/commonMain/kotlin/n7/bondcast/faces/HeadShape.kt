package n7.bondcast.faces

/**
 * Голова целиком: сетка лица с закрытыми глазами и ртом, два кольца вокруг — волосы, и прикидка шеи с плечами. Где волосы кончаются на самом
 * деле, решает шейдер по цвету: кольцо шире любых. Рисует [drawHeads], тексты — [LiveShaders.HEAD].
 *
 * @param top на сколько высот лица волосы уходят назад на макушке. @param side то же по бокам и внизу. @param hasBody с шеей и плечами
 */
internal class HeadShape(private val top: Double = 2.0, private val side: Double = .42, private val hasBody: Boolean = true) {

    /** x, y, глубина от ушей; нормаль, покров: 2 — лицо, 2..1 — волосы, 1..0 — мягкий край. */
    val vertices = VertexStream(if (hasBody) COUNT else BODY, 3, 4)
    val triangles: ShortArray get() = if (hasBody) WHOLE else SKIN_AND_HAIR

    /**
     * Сетка одна на все лица: наполнить, нарисовать, наполнить следующей.
     *
     * @param moved точки лица после искажения, x и y на экране: [JawWarp.moved] или свои. @param normals сетки [SKIN], уже измеренные.
     */
    fun fill(f: SlotFace, moved: Floats, normals: MeshNormals) {
        vertices.count = vertices.capacity
        face(f, moved, normals.data)
        hair(f, moved)
        if (hasBody) body(f, moved)
    }

    private fun face(f: SlotFace, moved: Floats, normals: Floats) {
        val d = vertices.data
        for (i in 0 until FaceMesh.POINTS) {
            val o = i * STRIDE
            d[o] = moved[i * 2]
            d[o + 1] = moved[i * 2 + 1]
            d[o + 2] = f.landmarks[i * 3 + 2] - f.earZ
            d[o + 3] = normals[i * 3]
            d[o + 4] = normals[i * 3 + 1]
            d[o + 5] = normals[i * 3 + 2]
            d[o + 6] = 2.0
        }
    }

    private fun hair(f: SlotFace, moved: Floats) {
        val d = vertices.data
        val s = f.size
        for (i in 0 until RING) {
            val k = FaceMesh.OVAL[i]
            val x = moved[k * 2]
            val y = moved[k * 2 + 1]
            var dx = x - f.headX
            var dy = y - f.headY
            val l = length(dx, dy).orOne()
            dx /= l
            dy /= l
            // 1 на макушке, −1 на подбородке
            val up = dx * f.axisY - dy * f.axisX
            val wide = smooth(-1.0, -.6, up)
            val inner = s * mix(.03, .19, wide)
            for (m in 0..1) {
                val o = (FaceMesh.POINTS + m * RING + i) * STRIDE
                val out = if (m == 0) inner else inner + s * mix(.05, .26, wide)
                val deep = if (m == 0) .10 else mix(top, side, smooth(-.35, .1, up))
                val nz = if (m == 0) .45 else .10
                d[o] = x + dx * out
                d[o + 1] = y + dy * out
                d[o + 2] = f.landmarks[k * 3 + 2] - f.earZ + s * deep
                d[o + 3] = dx * (1 - nz * .4)
                d[o + 4] = dy * (1 - nz * .4)
                d[o + 5] = nz
                d[o + 6] = 1.0 - m
            }
        }
    }

    /** Тяжесть тянет вниз по кадру, поэтому тело за наклоном головы не идёт. */
    private fun body(f: SlotFace, moved: Floats) {
        val d = vertices.data
        val s = f.size
        val middle = moved[FaceMesh.CHIN_TIP * 2] * .6 + f.headX * .4
        for (y in 0 until ROWS) for (x in 0 until COLUMNS) {
            val o = (BODY + y * COLUMNS + x) * STRIDE
            val side = if (x < 3) -1 else 1
            // 0 — у середины, 2 — мягкий край
            val k = if (x < 3) 2 - x else x - 3
            val half = BODY_WIDTH[y]
            d[o] = middle + side * s * (if (k == 2) half + .22 else if (k == 1) half else half * .4)
            d[o + 1] = f.headY + s * BODY_Y[y]
            d[o + 2] = s * .6
            d[o + 3] = side * (if (k == 0) .15 else .55)
            d[o + 4] = -.45
            d[o + 5] = .7
            d[o + 6] = if (k == 2) 0.0 else 1.0
        }
    }

    companion object {
        private const val STRIDE = 7
        private val RING = FaceMesh.OVAL.size

        // высоты и полуширины шеи, плеч и груди, в высотах лица от его середины
        private val BODY_Y = doubleArrayOf(.28, .60, .95, 2.4)
        private val BODY_WIDTH = doubleArrayOf(.36, .46, 1.02, 1.28)
        private const val ROWS = 4
        private const val COLUMNS = 6
        private val BODY = FaceMesh.POINTS + RING * 2
        private val COUNT = BODY + ROWS * COLUMNS

        private val EYE_LEFT = intArrayOf(7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163)
        private val EYE_RIGHT = intArrayOf(249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390)

        /** Лицо без дырок, всё по часовой стрелке. */
        val SKIN: ShortArray by lazy { FaceMesh.oriented + fan(EYE_LEFT) + fan(EYE_RIGHT, isTurned = true) + fan(FaceMesh.INNER) }

        private val SKIN_AND_HAIR: ShortArray by lazy {
            val rest = ArrayList<Int>()
            for (i in 0 until RING) {
                val j = (i + 1) % RING
                val a = FaceMesh.OVAL[i]
                val b = FaceMesh.OVAL[j]
                val c = FaceMesh.POINTS + i
                val d = FaceMesh.POINTS + j
                rest += listOf(a, b, c, b, d, c, c, d, c + RING, d, d + RING, c + RING)
            }
            SKIN + ShortArray(rest.size) { rest[it].toShort() }
        }

        private val WHOLE: ShortArray by lazy {
            val rest = ArrayList<Int>()
            for (y in 0 until ROWS - 1) for (x in 0 until COLUMNS - 1) {
                val a = BODY + y * COLUMNS + x
                rest += listOf(a, a + 1, a + COLUMNS, a + 1, a + COLUMNS + 1, a + COLUMNS)
            }
            SKIN_AND_HAIR + ShortArray(rest.size) { rest[it].toShort() }
        }

        /** Многоугольник — веером из первой точки. @param isTurned точки идут против часовой стрелки. */
        private fun fan(ring: IntArray, isTurned: Boolean = false) = ShortArray((ring.size - 2) * 3) {
            val corner = if (isTurned) (3 - it % 3) % 3 else it % 3
            ring[if (corner == 0) 0 else it / 3 + corner].toShort()
        }
    }
}
