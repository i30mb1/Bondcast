package n7.bondcast.faces

/** Плёнка между губ, когда рот открывается: сетка от верхней губы до нижней. Дыры в ней делает шейдер. */
internal class GumWeb {

    val stream = VertexStream((COLUMNS + 1) * (ROWS + 1), 4, 2)

    fun fill(f: GumFace) {
        stream.count = stream.capacity
        val wide = (f.left + f.right) * f.size
        for (i in 0..COLUMNS) {
            // самые уголки не берём: там рот закрыт
            val part = .012 + .976 * i / COLUMNS
            // край плёнки — на губе, а не на самом её краю
            val topX = mix(along(UPPER_IN, part, f.points, 0), along(UPPER_OUT, part, f.points, 0), .22)
            val topY = mix(along(UPPER_IN, part, f.points, 1), along(UPPER_OUT, part, f.points, 1), .22)
            val lowX = mix(along(FaceMesh.LOWER_IN, part, f.points, 0), along(FaceMesh.LOWER_OUT, part, f.points, 0), .22)
            val lowY = mix(along(FaceMesh.LOWER_IN, part, f.points, 1), along(FaceMesh.LOWER_OUT, part, f.points, 1), .22)
            val open = length(lowX - topX, lowY - topY)
            for (j in 0..ROWS) {
                val y = j / ROWS.toDouble()
                val o = (j * (COLUMNS + 1) + i) * stream.stride
                stream.data[o] = mix(topX, lowX, y)
                stream.data[o + 1] = mix(topY, lowY, y)
                stream.data[o + 2] = (part - .5) * wide
                stream.data[o + 3] = y
                stream.data[o + 4] = smooth(0.0, .15, y) * smooth(0.0, .15, 1 - y)
                stream.data[o + 5] = open
            }
        }
    }

    /** Точка губы: 0 — левый уголок, 1 — правый. */
    private fun along(lip: IntArray, part: Double, points: Floats, axis: Int): Double {
        val last = lip.size - 1
        val i = (part * last).toInt().coerceIn(0, last - 1)
        return curve(
            points[lip[maxOf(i - 1, 0)] * 2 + axis], points[lip[i] * 2 + axis], points[lip[i + 1] * 2 + axis],
            points[lip[minOf(i + 2, last)] * 2 + axis], part * last - i,
        )
    }

    companion object {
        const val COLUMNS = 40
        const val ROWS = 14
        private val UPPER_IN = intArrayOf(78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308)
        private val UPPER_OUT = intArrayOf(61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291)
    }
}
