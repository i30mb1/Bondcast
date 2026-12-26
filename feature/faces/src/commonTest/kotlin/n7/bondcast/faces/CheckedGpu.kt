package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Вместо рисования проверяет обещания [ArtGpu], на которые вправе положиться платформа: их нарушение в Metal роняет приложение, а не
 * портит точку. И записывает проходы: цель и что с её прежним, а с отступом — чем, из чего и где рисуем. Доли — в тысячных.
 */
internal class CheckedGpu(private val doesHalf: Boolean = true, override val buildsAside: Boolean = true) : ArtGpu {

    class Texture(val name: String) : ArtTexture
    class Output(override val width: Int, override val height: Int) : ArtSurface

    private class Target(
        val name: String, override val width: Int, override val height: Int, val formats: List<ArtFormat>, val isMipmapped: Boolean,
        val hasDepth: Boolean, val isSmooth: Boolean,
    ) : ArtTarget {
        val parts = formats.indices.map { Texture(if (it == 0) name else "$name.${it + 1}") }
        override val texture get() = parts[0]
        override val second get() = parts[1]
    }

    private class Numbers(val count: Int, val highest: Int) : ArtNumbers
    private class Vertices(val stream: VertexStream, val isCopied: Boolean, val numbers: Numbers?) : ArtVertices {
        /** Наполнение [ArtGpu.mesh]: потом его не меняют. */
        var steady: FloatArray? = null
        val shape = if (isCopied) "полоски" else if (numbers != null) "сетка" else "треугольники"
    }

    private inner class Program(val spec: ProgramSpec) : ArtProgram {
        var isFinished = false
        val textures = HashMap<String, Texture>()
        val numbers = HashMap<String, Int>()
        private val text = spec.vertex + spec.fragment

        /** Имя → чисел в одном элементе; у картинок — ноль. */
        private val uniforms = Regex("uniform (\\w+) ([^;]+);").findAll(text)
            .flatMap { found -> found.groupValues[2].split(',').map { it.trim().substringBefore('[') to SIZES.getValue(found.groupValues[1]) } }
            .toMap()
        val pictures = uniforms.filterValues { it == 0 }.keys

        init {
            assertTrue(pictures.size <= PICTURES, "${spec.name}: картинок ${pictures.size}")
        }

        override fun submit() = Unit
        override val isReady get() = true
        override fun finish() {
            isFinished = true
        }

        /** @param size сколько чисел в элементе, как у GL: `vec3` одним числом не задать. */
        private fun number(name: String, size: Int, isRight: Boolean = true) {
            assertEquals(this, used, "число $name чужой программе")
            assertTrue(isRight, "${spec.name}: $name")
            uniforms[name]?.let { assertEquals(it, size, "${spec.name}: $name") }
            numbers[name] = size
        }

        override fun set(name: String, value: Int) = number(name, 1)
        override fun set(name: String, value: Float) = number(name, 1, value.isFinite())
        override fun set(name: String, x: Float, y: Float) = number(name, 2, x.isFinite() && y.isFinite())
        override fun set(name: String, x: Float, y: Float, z: Float) = number(name, 3, x.isFinite() && y.isFinite() && z.isFinite())
        override fun set(name: String, x: Float, y: Float, z: Float, w: Float) =
            number(name, 4, x.isFinite() && y.isFinite() && z.isFinite() && w.isFinite())
        override fun set(name: String, values: IntArray) = number(name, 1)
        override fun set2(name: String, values: FloatArray) = vectors(name, 2, values)
        override fun set3(name: String, values: FloatArray) = vectors(name, 3, values)
        override fun set4(name: String, values: FloatArray) = vectors(name, 4, values)
        private fun vectors(name: String, size: Int, values: FloatArray) =
            number(name, size, values.isNotEmpty() && values.size % size == 0 && values.all { it.isFinite() })

        override fun set(name: String, texture: ArtTexture) {
            assertEquals(this, used, "картинка $name чужой программе")
            textures[name] = texture as Texture
        }

        /** Каждое имя из текста задано. */
        fun check() {
            for ((name, size) in uniforms) {
                if (size == 0) assertTrue(name in textures, "${spec.name}: нет картинки $name")
                else assertTrue(name in numbers, "${spec.name}: нет числа $name")
            }
        }
    }

    /** Проходы последнего кадра. */
    val lines = ArrayList<String>()
    val specs = ArrayList<ProgramSpec>()
    private val alive = ArrayList<Target>()
    private var used: Program? = null
    private var share = 0f
    private var opened: ArtSurface? = null
    private var isFrame = false
    private var isPortion = false

    /** Байт, отданных видеочипу в этой части подготовки. */
    private var sent = 0

    val isEmpty: Boolean get() = alive.isEmpty()

    override val name = "проверка"
    override fun start() = check(doesHalf) { "не умеет" }
    override fun portion(work: () -> Boolean): Boolean {
        isPortion = true
        sent = 0
        return work().also {
            isPortion = false
            assertTrue(sent <= SENT, "за один кадр камеры отдано $sent байт")
        }
    }

    override fun program(spec: ProgramSpec): ArtProgram {
        assertTrue(spec.into.isNotEmpty() && (!spec.isCopied || spec.vertices.isNotEmpty()))
        specs += spec
        return Program(spec)
    }

    override fun target(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean, hasDepth: Boolean, isRepeated: Boolean,
        isSmooth: Boolean,
    ): ArtTarget {
        assertTrue(isPortion && width > 0 && height > 0)
        assertTrue(!isSmooth || formats.size == 1, "$name: сводить пробы умеем в один выход")
        val known = if (alive.any { it.name == name }) name + "2" else name
        return Target(known, width, height, formats.toList(), isMipmapped, hasDepth, isSmooth).also { alive += it }
    }

    override fun texture(side: Int, levels: List<FloatArray>): ArtTexture {
        assertTrue(isPortion)
        assertEquals(List(levels.size) { (side shr it) * (side shr it) * 4 }, levels.map { it.size })
        assertEquals(1, side shr levels.size - 1)
        sent += levels.sumOf { it.size } * 2
        return Texture("noise")
    }

    override fun table(name: String, width: Int, height: Int, points: FloatArray): ArtTexture {
        assertTrue(isPortion && points.size >= width * height * 4 && points.all { it.isFinite() })
        return Texture(name)
    }

    override fun picture(name: String, width: Int, height: Int, pixels: ByteArray, levels: Int): ArtTexture {
        assertTrue(isPortion && pixels.size >= width * height * 4 && levels >= 1 && max(width, height) shr levels - 1 > 0)
        sent += pixels.size
        return Texture(name)
    }

    override fun numbers(triangles: ShortArray): ArtNumbers {
        assertTrue(isPortion && triangles.isNotEmpty() && triangles.size % 3 == 0)
        sent += triangles.size * 2
        return Numbers(triangles.size, triangles.maxOf { it.toInt() and 0xffff })
    }

    override fun strips(stream: VertexStream): ArtVertices = Vertices(stream, isCopied = true, numbers = null)
    override fun triangles(stream: VertexStream, numbers: ArtNumbers?): ArtVertices {
        numbers as Numbers?
        assertTrue(numbers == null || numbers.highest < stream.capacity, "номер вершины больше потока")
        return Vertices(stream, isCopied = false, numbers)
    }

    override fun mesh(stream: VertexStream, numbers: ArtNumbers): ArtVertices {
        assertTrue(isPortion && stream.count == stream.capacity)
        sent += stream.data.raw.size * 4
        return (triangles(stream, numbers) as Vertices).also { it.steady = stream.data.raw.copyOf() }
    }

    override fun release(target: ArtTarget) {
        assertTrue(alive.remove(target))
    }

    override fun release() = alive.clear()

    override fun begin() {
        assertFalse(isFrame)
        isFrame = true
        lines.clear()
    }

    override fun end() {
        assertTrue(isFrame)
        isFrame = false
        close()
    }

    private fun close() {
        opened = null
        used = null
    }

    override fun open(surface: ArtSurface, start: ArtStart) {
        assertTrue(isFrame)
        close()
        if (surface is Target && surface.isSmooth) assertTrue(start is ArtStart.Clear, "${surface.name}: пробы прошлого прохода уже забыты")
        opened = surface
        val how = when (start) {
            ArtStart.Keep -> "поверх"
            ArtStart.Overwrite -> "целиком"
            is ArtStart.Clear -> "с нуля " + start.color.joinToString(" ") { "${(it * 1000).roundToInt()}" }
        }
        lines += "${(surface as? Target)?.name ?: "output"} $how"
    }

    override fun clear(target: ArtTarget, cut: IntArray) {
        assertTrue(isFrame)
        close()
        assertInside(cut, target)
        lines += "${(target as Target).name} стереть ${cut.joinToString(" ")}"
    }

    override fun use(program: ArtProgram, share: Float) {
        program as Program
        val spec = program.spec
        assertTrue(program.isFinished)
        val target = assertNotNull(opened) as? Target
        assertEquals(target?.formats ?: listOf(ArtFormat.OUTPUT), spec.into, spec.name)
        assertEquals(target?.hasDepth ?: false, spec.depth != ArtDepth.NONE, spec.name)
        assertEquals(target?.isSmooth ?: false, spec.isSmooth, spec.name)
        program.textures.clear()
        used = program
        this.share = share
    }

    override fun drawFull(cut: IntArray?) {
        cut?.let { assertInside(it, assertNotNull(opened)) }
        draw(emptyList(), isCopied = false, if (cut == null) "вся" else "кусок ${cut.joinToString(" ")}")
    }

    override fun draw(vertices: ArtVertices) = with(vertices as Vertices) {
        assertTrue(stream.count > 0)
        steady?.let { assertTrue(it.contentEquals(stream.data.raw), "сетка поменялась") }
        // по номерам рисуются все, поэтому и вершины нужны все
        if (numbers != null) assertTrue(numbers.highest < stream.count, "номер вершины больше наполненного")
        draw(stream.parts.toList(), isCopied, "$shape ${stream.count}")
    }

    private fun draw(parts: List<Int>, isCopied: Boolean, what: String) {
        val program = assertNotNull(used)
        val spec = program.spec
        assertEquals(spec.vertices, parts, spec.name)
        assertEquals(spec.isCopied, isCopied, spec.name)
        program.check()
        val target = opened as? Target
        if (target != null) assertTrue(program.textures.values.none { it in target.parts }, "${spec.name} читает то, во что рисует")
        val blend = if (spec.blend == ArtBlend.MIX) "MIX ${(share * 1000).roundToInt()}" else "${spec.blend}"
        val from = program.pictures.sorted().joinToString(" ") { "$it=${program.textures.getValue(it).name}" }
        lines += "  " + listOf("${spec.name} $blend", from, what).filter { it.isNotEmpty() }.joinToString(" | ")
    }

    private fun assertInside(cut: IntArray, surface: ArtSurface) {
        assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[2] > 0 && cut[3] > 0, cut.toList().toString())
        assertTrue(cut[0] + cut[2] <= surface.width && cut[1] + cut[3] <= surface.height, cut.toList().toString())
    }

    override fun buildMipmaps(target: ArtTarget) {
        assertTrue(isFrame && (target as Target).isMipmapped)
        close()
        lines += "  уменьшить ${target.name}"
    }

    private companion object {
        const val PICTURES = 16

        /** Самая большая готовая картинка: больше и вместе с ней ничего. */
        const val SENT = 768 * 768 * 4
        val SIZES = mapOf("sampler2D" to 0, "int" to 1, "float" to 1, "vec2" to 2, "vec3" to 3, "vec4" to 4)
    }
}
