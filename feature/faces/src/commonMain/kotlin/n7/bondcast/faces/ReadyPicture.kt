package n7.bondcast.faces

/**
 * Готовая картинка из файла приложения: то, что на телефоне считать слишком долго. RGBA по байту, строки снизу вверх — как ждёт
 * [ArtGpu.picture]. Файл пишет lab/faces/shader/smoke.mjs, порядок байтов описан там.
 *
 * Не PNG и не WebP: система при чтении домножает цвет на прозрачность, а здесь в четырёх каналах просто числа.
 */
internal class ReadyPicture(private val file: ByteArray) {

    val width = short(0)
    val height = short(2)
    val pixels = ByteArray(width * height * 4)

    /** Строк за раз. */
    private val band = short(4)
    private val plain = ByteArray(band * width * 4)

    /** Уровень → яркость. */
    private val shades = file[6].toInt().let { top -> ByteArray(top + 1) { ((it * 255 + top / 2) / top).toByte() } }

    /** Уровни прошлой строки, по цветам подряд. */
    private val below = IntArray(width * 4)
    private var from = 8
    private var row = 0

    /** Разбирает следующую полосу: на телефоне пара миллисекунд. @return готова ли вся. */
    fun fill(): Boolean {
        val rows = minOf(band, height - row)
        val size = short(from) or (short(from + 2) shl 16)
        inflate(file, from + 4, size, plain, rows * width * 4)
        from += 4 + size
        var at = 0
        for (y in row until row + rows) for (c in 0..3) {
            var left = 0
            for (x in 0 until width) {
                val o = c * width + x
                // хранится разница со средним соседей
                left = (left + below[o] shr 1) + plain[at++] and 0xff
                below[o] = left
                pixels[(y * width + x) * 4 + c] = shades[left]
            }
        }
        row += rows
        return row == height
    }

    private fun short(at: Int): Int = (file[at].toInt() and 0xff) or (file[at + 1].toInt() and 0xff shl 8)
}

/** Файл из `commonMain/resources/faces`; на iPhone он лежит в приложении, см. README. @throws IllegalStateException его нет. */
internal expect fun appFile(name: String): ByteArray

/** Разжимает deflate с заголовком zlib. @param from откуда и сколько байт сжато. @param count сколько обязано получиться. */
internal expect fun inflate(packed: ByteArray, from: Int, size: Int, into: ByteArray, count: Int)
