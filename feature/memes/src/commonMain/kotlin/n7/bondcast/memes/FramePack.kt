package n7.bondcast.memes

import okio.FileHandle

/**
 * Пачка кадров мема: docs/memes.md, «Пачка кадров». Держит только таблицы, сами кадры читаются с диска по одному.
 *
 * Мем идёт по кругу, поэтому шаги нумеруются подряд через все круги: шаг 0 — первый, шаг [steps] — начало второго круга.
 */
internal class FramePack private constructor(
    val width: Int,
    val height: Int,
    /** Конец шага в мс от начала круга, по возрастанию. */
    private val ends: IntArray,
    private val frames: IntArray,
    private val offsets: LongArray,
    private val lengths: IntArray,
) {
    val steps: Int get() = ends.size

    val roundMs: Int get() = ends.last()

    val maxFrameBytes: Int get() = lengths.max()

    /** Какой шаг на экране в [positionMs]. */
    fun stepAt(positionMs: Long): Long {
        val inRound = (positionMs % roundMs).toInt()
        var low = 0
        var high = ends.size - 1
        while (low < high) {
            val middle = (low + high) / 2
            if (ends[middle] > inRound) high = middle else low = middle + 1
        }
        return positionMs / roundMs * steps + low
    }

    /** Когда шаг [step] начинается, мс от начала мема. */
    fun startOf(step: Long): Long {
        val inRound = (step % steps).toInt()
        return step / steps * roundMs + if (inRound == 0) 0 else ends[inRound - 1]
    }

    /** Кадр шага [step] — в начало [into]. @return его длина. */
    fun read(file: FileHandle, step: Long, into: ByteArray): Int {
        val frame = frames[(step % steps).toInt()]
        val length = lengths[frame]
        file.readFully(offsets[frame], into, length)
        return length
    }

    companion object {
        const val MAX_BYTES: Long = 20L * 1024 * 1024
        private const val MAX_SIDE = 640
        private const val MAX_STEPS = 400L
        private const val MAX_ROUND_MS = 60_000L
        private const val HEADER = 18

        /** @throws IllegalArgumentException непохоже на правду: такой мем показывать нельзя. */
        fun parse(file: FileHandle): FramePack {
            val size = file.size()
            require(size in HEADER..MAX_BYTES) { "размер $size" }
            val header = ByteArray(HEADER).also { file.readFully(0, it, HEADER) }
            require(header.decodeToString(0, 4) == "BCFP") { "не пачка кадров" }
            require(header[4].toInt() == 1) { "версия ${header[4]}" }
            val width = header.u16(6)
            val height = header.u16(8)
            require(width in 1..MAX_SIDE && height in 1..MAX_SIDE) { "кадр ${width}x$height" }
            val steps = header.u32(10)
            val count = header.u32(14)
            require(steps in 1..MAX_STEPS && count in 1..steps) { "шагов $steps, кадров $count" }

            val tables = ByteArray(((steps + count) * 8).toInt())
            val body = HEADER + tables.size.toLong()
            require(body < size) { "таблицы обрезаны" }
            file.readFully(HEADER.toLong(), tables, tables.size)

            val offsets = LongArray(count.toInt())
            val lengths = IntArray(count.toInt())
            for (i in offsets.indices) {
                val at = (steps.toInt() + i) * 8
                val offset = tables.u32(at)
                val length = tables.u32(at + 4)
                require(offset >= body && length > 0 && offset + length <= size) { "кадр $i за пределами файла" }
                offsets[i] = offset
                lengths[i] = length.toInt()
            }

            // одинаковые соседние шаги — один: распаковывать то же самое второй раз незачем
            val ends = ArrayList<Int>()
            val frames = ArrayList<Int>()
            var last = 0L
            for (i in 0 until steps.toInt()) {
                val end = tables.u32(i * 8)
                val frame = tables.u32(i * 8 + 4)
                require(end > last && end <= MAX_ROUND_MS) { "шаг $i кончается в $end" }
                require(frame < count) { "шаг $i без кадра" }
                last = end
                if (frames.lastOrNull() == frame.toInt()) {
                    ends[ends.lastIndex] = end.toInt()
                } else {
                    ends += end.toInt()
                    frames += frame.toInt()
                }
            }
            return FramePack(width, height, ends.toIntArray(), frames.toIntArray(), offsets, lengths)
        }

        private fun ByteArray.u16(at: Int): Int = (this[at].toInt() and 0xFF shl 8) or (this[at + 1].toInt() and 0xFF)

        private fun ByteArray.u32(at: Int): Long = (u16(at).toLong() shl 16) or u16(at + 2).toLong()
    }
}

/** [FileHandle.read] вправе вернуть меньше, чем просили. */
private fun FileHandle.readFully(from: Long, into: ByteArray, count: Int) {
    var done = 0
    while (done < count) {
        val read = read(from + done, into, done, count - done)
        require(read > 0) { "файл обрезан" }
        done += read
    }
}
