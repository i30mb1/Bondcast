package n7.bondcast.faces

/** Ряды чисел из файлов, которые пишут jaws.mjs и horn.mjs: каждое — разница с прошлым. */
internal class PackedRows(private val plain: ByteArray) {

    private var from = 0

    /** По два байта: сначала все младшие, потом все старшие. */
    inline fun words(count: Int, put: (Int, Int) -> Unit) {
        var last = 0
        for (i in 0 until count) {
            last = (last + (plain[from + i].toInt() and 0xff) + (plain[from + count + i].toInt() shl 8)).toShort().toInt()
            put(i, last)
        }
        from += count * 2
    }

    inline fun bytes(count: Int, put: (Int, Int) -> Unit) {
        var last = 0
        for (i in 0 until count) {
            last = last + plain[from + i] and 0xff
            put(i, last)
        }
        from += count
    }
}

/** Сетка из файла. */
internal class ReadyMesh(val vertices: VertexStream, val triangles: ShortArray)

/** Число из двух байт, младший первым. */
internal fun ByteArray.short(at: Int): Int = (this[at].toInt() and 0xff) or (this[at + 1].toInt() and 0xff shl 8)
