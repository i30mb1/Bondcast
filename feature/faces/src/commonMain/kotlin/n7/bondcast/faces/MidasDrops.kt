package n7.bondcast.faces

/** Свободно падающие капли одного лица: помним, как сорвались, а место считаем по времени. */
internal class MidasDrops {

    val data = DoubleArray(MOST * STRIDE)
    var count = 0
        private set

    fun add(x: Double, y: Double, speedX: Double, speedY: Double, radius: Double, born: Double) {
        if (count == MOST) return
        val o = count++ * STRIDE
        data[o + X] = x
        data[o + Y] = y
        data[o + SPEED_X] = speedX
        data[o + SPEED_Y] = speedY
        data[o + RADIUS] = radius
        data[o + BORN] = born
    }

    /** Убрать упавшие. */
    fun drop(t: Double, bottom: Double) {
        var kept = 0
        for (i in 0 until count) {
            val o = i * STRIDE
            if (data[o + Y] >= bottom || t - data[o + BORN] >= LIFE) continue
            if (kept != i) data.copyInto(data, kept * STRIDE, o, o + STRIDE)
            kept++
        }
        count = kept
    }

    fun clear() {
        count = 0
    }

    companion object {
        const val X = 0
        const val Y = 1
        const val SPEED_X = 2
        const val SPEED_Y = 3
        const val RADIUS = 4
        const val BORN = 5
        const val STRIDE = 6

        /** С пяти потёков по четыре и одна с носа. */
        private const val MOST = 24
        private const val LIFE = 1.2
    }
}
