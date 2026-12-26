package n7.bondcast.faces

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Вместо рисования пишет всё, что эффект просит у видеочипа, в папку: calls.jsonl — вызов на строку, floats.bin — длинные числа, строки
 * говорят, с какого места и сколько. Проигрывает lab/faces/shader/replay.mjs, там же разбор этих строк.
 *
 * Обещания [ArtGpu] здесь не проверяются, это дело [CheckedGpu].
 */
internal class RecordGpu(folder: File) : ArtGpu, Closeable {

    object Camera : ArtTexture
    class Output(override val width: Int, override val height: Int) : ArtSurface

    private class Texture(val id: String) : ArtTexture
    private class Target(val id: Int, override val width: Int, override val height: Int) : ArtTarget {
        override val texture = Texture("$id")
        override val second = Texture("$id-2")
    }

    private class Numbers(val triangles: List<Int>) : ArtNumbers
    private class Vertices(val id: Int, val stream: VertexStream) : ArtVertices {
        var isSteady = false
    }

    private inner class Program(val spec: ProgramSpec) : ArtProgram {
        val id = count++
        private val units = ArrayList<String>()

        override fun submit() = with(spec) { write("program", id, name, header, vertex, fragment, blend, depth == ArtDepth.NEAREST, isOneSided) }
        override val isReady get() = true
        override fun finish() = Unit

        override fun set(name: String, value: Int) = write("int", name, listOf(value))
        override fun set(name: String, values: IntArray) = write("int", name, values)
        override fun set(name: String, value: Float) = write("float", name, 1, listOf(value))
        override fun set(name: String, x: Float, y: Float) = write("float", name, 2, listOf(x, y))
        override fun set(name: String, x: Float, y: Float, z: Float) = write("float", name, 3, listOf(x, y, z))
        override fun set(name: String, x: Float, y: Float, z: Float, w: Float) = write("float", name, 4, listOf(x, y, z, w))
        override fun set2(name: String, values: FloatArray) = write("float", name, 2, values)
        override fun set3(name: String, values: FloatArray) = write("float", name, 3, values)
        override fun set4(name: String, values: FloatArray) = write("float", name, 4, values)
        override fun set(name: String, texture: ArtTexture) {
            if (name !in units) units += name
            write("texture", name, units.indexOf(name), if (texture is Texture) texture.id else "camera")
        }
    }

    private val lines = folder.apply { mkdirs() }.resolve("calls.jsonl").bufferedWriter()
    private val floats = folder.resolve("floats.bin").outputStream().buffered()
    private var written = 0
    private var count = 0

    override val name = "запись"
    override val buildsAside = false

    // ---------- строки

    fun write(call: String, vararg values: Any?) = lines.write("[\"$call\"${values.joinToString("") { ",${json(it)}" }}]\n")

    private fun json(it: Any?): String = when (it) {
        null, is Int, is Boolean -> "$it"
        is Float -> "$it".also { text -> check(it.isFinite()) { "в видеочип ушло $text" } }
        is List<*> -> it.joinToString(",", "[", "]", transform = ::json)
        is IntArray -> json(it.toList())
        is FloatArray -> json(it.toList())
        else -> "\"" + "$it".replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n") + "\""
    }

    /** @return с какого места и сколько. */
    fun store(data: FloatArray, size: Int): List<Int> {
        val bytes = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until size) bytes.putFloat(data[i].also { check(it.isFinite()) { "число $i — $it" } })
        floats.write(bytes.array())
        return listOf(written, size).also { written += size }
    }

    // ---------- сборка

    override fun start() = Unit
    override fun portion(work: () -> Boolean): Boolean = work()
    override fun program(spec: ProgramSpec): ArtProgram = Program(spec)

    override fun target(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean, hasDepth: Boolean, isRepeated: Boolean,
        isSmooth: Boolean,
    ): ArtTarget {
        write("target", count, name, width, height, formats.toList(), isMipmapped, hasDepth, isRepeated, isSmooth)
        return Target(count++, width, height)
    }

    override fun texture(side: Int, levels: List<FloatArray>): ArtTexture {
        write("tile", count, side, levels.map { store(it, it.size) })
        return Texture("${count++}")
    }

    override fun table(name: String, width: Int, height: Int, points: FloatArray): ArtTexture {
        write("table", count, width, height, store(points, width * height * 4))
        return Texture("${count++}")
    }

    /** Точка — ровно одно число файла. */
    override fun picture(name: String, width: Int, height: Int, pixels: ByteArray, levels: Int): ArtTexture {
        write("picture", count, width, height, listOf(written, width * height), levels)
        floats.write(pixels, 0, width * height * 4)
        written += width * height
        return Texture("${count++}")
    }

    override fun numbers(triangles: ShortArray): ArtNumbers = Numbers(triangles.map { it.toInt() and 0xffff })
    override fun strips(stream: VertexStream): ArtVertices = vertices(stream, isCopied = true, numbers = null)
    override fun triangles(stream: VertexStream, numbers: ArtNumbers?): ArtVertices = vertices(stream, isCopied = false, numbers as Numbers?)

    override fun mesh(stream: VertexStream, numbers: ArtNumbers): ArtVertices {
        val made = triangles(stream, numbers) as Vertices
        write("fill", made.id, stream.count, store(stream.data.raw, stream.count * stream.stride))
        return made.also { it.isSteady = true }
    }

    private fun vertices(stream: VertexStream, isCopied: Boolean, numbers: Numbers?): ArtVertices {
        write("vertices", count, stream.parts, isCopied, numbers?.triangles)
        return Vertices(count++, stream)
    }

    override fun release(target: ArtTarget) = write("release", (target as Target).id)
    override fun release() = Unit

    // ---------- кадр

    override fun begin() = write("begin")
    override fun end() = write("end")

    override fun open(surface: ArtSurface, start: ArtStart) {
        val id = if (surface is Target) surface.id else -1
        when (start) {
            ArtStart.Keep -> write("open", id, "KEEP")
            ArtStart.Overwrite -> write("open", id, "OVERWRITE")
            is ArtStart.Clear -> write("open", id, "CLEAR", start.color)
        }
    }

    override fun clear(target: ArtTarget, cut: IntArray) = write("clear", (target as Target).id, cut)
    override fun use(program: ArtProgram, share: Float) = write("use", (program as Program).id, share)
    override fun drawFull(cut: IntArray?) = write("full", cut)

    override fun draw(vertices: ArtVertices) = with(vertices as Vertices) {
        if (isSteady) write("draw", id, stream.count, null)
        else if (stream.count > 0) write("draw", id, stream.count, store(stream.data.raw, stream.count * stream.stride))
    }

    override fun buildMipmaps(target: ArtTarget) = write("mipmaps", (target as Target).id)

    override fun close() {
        lines.close()
        floats.close()
    }
}
