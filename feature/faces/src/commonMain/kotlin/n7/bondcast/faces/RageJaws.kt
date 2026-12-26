package n7.bondcast.faces

/** Челюсти для [RageArt]: две подробные, две грубые, в паре нижняя первой. Считать их на телефоне слишком долго: файл пишет lab/faces/shader/jaws.mjs, порядок байтов — там. */
internal class RageJaws(private val file: ByteArray) {

    private var next = 0
    private var count = 0
    private var numbers = 0
    private var plain = ByteArray(0)

    /** Грубые [read] прочтёт первыми. */
    fun skipFine() = repeat(2) { next += HEAD + packed() }

    /** Разжимает следующую челюсть: подробная — половина работы, и телефону её лучше делать в другой кадр, чем [read]. */
    fun unpack() {
        count = file.short(next)
        numbers = file.short(next + 2) * 3
        plain = ByteArray(count * VERTEX_BYTES + numbers * 2)
        inflate(file, next + HEAD, packed(), plain, plain.size)
        next += HEAD + packed()
    }

    private fun packed() = file.short(next + 4) or (file.short(next + 6) shl 16)

    /** Челюсть после [unpack]. У вершины место, нормаль и четыре числа для [RageShaders.TEETH]: впадины, номер зуба или 0 у десны, высота, глубина во рту. */
    fun read(): ReadyMesh {
        val rows = PackedRows(plain)
        val triangles = ShortArray(numbers)
        val vertices = VertexStream(count, 3, 3, 4)
        val d = vertices.data
        repeat(count) { vertices.next() }
        for (c in 0..2) rows.words(count) { i, x -> d[i * STRIDE + c] = x / 32767.0 * REACH }
        for (c in 3..5) rows.bytes(count) { i, x -> d[i * STRIDE + c] = x.toByte() / 127.0 }
        for (c in 6..9) rows.bytes(count) { i, x -> d[i * STRIDE + c] = if (c == TOOTH) x.toDouble() else x / 255.0 }
        rows.words(triangles.size) { i, x -> triangles[i] = x.toShort() }
        plain = ByteArray(0)
        return ReadyMesh(vertices, triangles)
    }

    companion object {
        /** Глубина оси, вокруг которой раскрываются обе. */
        const val HINGE = -.10

        /** Дальше этого от середины точек нет. */
        private const val REACH = .6
        private const val HEAD = 8
        private const val VERTEX_BYTES = 13
        private const val STRIDE = 10
        private const val TOOTH = 7
    }
}
