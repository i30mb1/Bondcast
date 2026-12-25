package n7.bondcast.faces

/** Две челюсти для [RageArt], нижняя первой. Считать их на телефоне слишком долго: файл пишет lab/faces/shader/jaws.mjs, порядок байтов — там. */
internal class RageJaws(private val file: ByteArray) {

    /** @param vertices место, нормаль, четыре числа для [RageShaders.TEETH]: впадины, номер зуба или 0 у десны, высота, глубина во рту. */
    class Jaw(val vertices: VertexStream, val triangles: ShortArray)

    private var next = 0
    private var plain = ByteArray(0)
    private var from = 0

    /** Следующая челюсть; на телефоне — несколько миллисекунд. */
    fun read(): Jaw {
        val count = short(next)
        val triangles = ShortArray(short(next + 2) * 3)
        val size = short(next + 4) or (short(next + 6) shl 16)
        plain = ByteArray(count * VERTEX_BYTES + triangles.size * 2)
        from = 0
        inflate(file, next + 8, size, plain, plain.size)
        next += 8 + size
        val vertices = VertexStream(count, 3, 3, 4)
        val d = vertices.data
        repeat(count) { vertices.next() }
        for (c in 0..2) words(count) { i, x -> d[i * STRIDE + c] = x / 32767.0 * REACH }
        for (c in 3..5) bytes(count) { i, x -> d[i * STRIDE + c] = x.toByte() / 127.0 }
        for (c in 6..9) bytes(count) { i, x -> d[i * STRIDE + c] = if (c == TOOTH) x.toDouble() else x / 255.0 }
        words(triangles.size) { i, x -> triangles[i] = x.toShort() }
        plain = ByteArray(0)
        return Jaw(vertices, triangles)
    }

    /** Ряд чисел по два байта, хранятся разницы: сначала все младшие байты, потом все старшие. */
    private inline fun words(count: Int, put: (Int, Int) -> Unit) {
        var last = 0
        for (i in 0 until count) {
            last = (last + (plain[from + i].toInt() and 0xff) + (plain[from + count + i].toInt() shl 8)).toShort().toInt()
            put(i, last)
        }
        from += count * 2
    }

    private inline fun bytes(count: Int, put: (Int, Int) -> Unit) {
        var last = 0
        for (i in 0 until count) {
            last = last + plain[from + i] and 0xff
            put(i, last)
        }
        from += count
    }

    private fun short(at: Int): Int = (file[at].toInt() and 0xff) or (file[at + 1].toInt() and 0xff shl 8)

    companion object {
        /** Глубина оси, вокруг которой раскрываются обе. */
        const val HINGE = -.10

        /** Дальше этого от середины точек нет. */
        private const val REACH = .6
        private const val VERTEX_BYTES = 13
        private const val STRIDE = 10
        private const val TOOTH = 7
    }
}
