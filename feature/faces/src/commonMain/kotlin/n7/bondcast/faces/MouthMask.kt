package n7.bondcast.faces

/** Просвет раскрытого рта всех лиц: треугольники для [drawMouth]. */
internal class MouthMask(faces: Int) {

    val stream = VertexStream(faces * LipRing.THROAT, *PARTS.toIntArray())
    private val lips = LipRing(soft = 2.5)

    fun clear() {
        stream.count = 0
    }

    /** @param moved [JawWarp.moved]. @param open 0..1; почти закрытый не рисуем. */
    fun add(moved: Floats, open: Double) {
        if (open < .02) return
        lips.build(moved, open)
        val top = FaceMesh.LIP_TOP * 2
        val bottom = FaceMesh.LIP_BOTTOM * 2
        val d = stream.data
        lips.throat((moved[top] + moved[bottom]) / 2, (moved[top + 1] + moved[bottom + 1]) / 2, open, open * .5) { x, y, a, b ->
            val o = stream.next()
            d[o] = x
            d[o + 1] = y
            d[o + 2] = a
            d[o + 3] = b
        }
    }

    companion object {
        val PARTS = listOf(2, 2)
    }
}
