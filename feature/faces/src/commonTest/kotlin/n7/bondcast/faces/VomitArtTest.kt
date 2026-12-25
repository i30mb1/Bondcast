package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Обещания [ArtGpu], на которые вправе положиться платформа: их нарушение в Metal роняет приложение, а не портит точку. */
class VomitArtTest {

    private class Texture(val name: String) : ArtTexture

    private class Target(val name: String, override val width: Int, override val height: Int, val formats: List<ArtFormat>) : ArtTarget {
        val parts = formats.map { Texture(name) }
        override val texture get() = parts[0]
        override val second get() = parts[1]
    }

    private class Program(val spec: ProgramSpec, val gpu: Checked) : ArtProgram {
        var isFinished = false
        val textures = HashMap<String, Texture>()
        val numbers = HashSet<String>()
        override fun submit() = Unit
        override val isReady get() = true
        override fun finish() {
            isFinished = true
        }

        private fun number(name: String, isRight: Boolean = true) {
            assertEquals(this, gpu.used, "число $name чужой программе")
            assertTrue(isRight, name)
            numbers += name
        }

        override fun set(name: String, value: Int) = number(name)
        override fun set(name: String, value: Float) = number(name, value.isFinite())
        override fun set(name: String, x: Float, y: Float) = number(name, x.isFinite() && y.isFinite())
        override fun set(name: String, values: IntArray) = number(name)
        override fun set3(name: String, values: FloatArray) = number(name, values.size % 3 == 0)
        override fun set4(name: String, values: FloatArray) = number(name, values.size % 4 == 0)
        override fun set(name: String, texture: ArtTexture) {
            assertEquals(this, gpu.used)
            textures[name] = texture as Texture
        }
    }

    private class Vertices(val stream: VertexStream, val isCopied: Boolean) : ArtVertices

    private object Numbers : ArtNumbers

    private class Checked(private val doesHalf: Boolean = true) : ArtGpu {
        val passes = ArrayList<String>()
        val programs = ArrayList<Program>()
        val alive = ArrayList<Target>()
        var drawn = 0
        var used: Program? = null
        private var opened: ArtSurface? = null
        private var isFrame = false
        private var isPortion = false

        override val name = "проверка"
        override val buildsAside = true
        override fun start() = check(doesHalf) { "не умеет" }
        override fun portion(work: () -> Boolean): Boolean {
            isPortion = true
            return work().also { isPortion = false }
        }

        override fun program(spec: ProgramSpec) = Program(spec, this).also { programs += it }
        override fun target(name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean): ArtTarget {
            assertTrue(isPortion && width > 0 && height > 0)
            return Target(name, width, height, formats.toList()).also { alive += it }
        }
        override fun texture(side: Int, levels: List<FloatArray>): ArtTexture {
            assertEquals(List(levels.size) { (side shr it) * (side shr it) * 4 }, levels.map { it.size })
            assertEquals(1, side shr levels.size - 1)
            return Texture("noise")
        }
        override fun numbers(triangles: ShortArray): ArtNumbers = Numbers
        override fun strips(stream: VertexStream): ArtVertices = Vertices(stream, isCopied = true)
        override fun triangles(stream: VertexStream, numbers: ArtNumbers?): ArtVertices = Vertices(stream, isCopied = false)
        override fun release(target: ArtTarget) {
            assertTrue(alive.remove(target))
        }
        override fun release() = alive.clear()

        override fun begin() {
            assertFalse(isFrame)
            isFrame = true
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
            opened = surface
            passes += (surface as? Target)?.name ?: "output"
        }
        override fun clear(target: ArtTarget, cut: IntArray) {
            assertTrue(isFrame)
            close()
            assertInside(cut, target)
        }
        override fun use(program: ArtProgram, share: Float) {
            program as Program
            assertTrue(program.isFinished)
            assertEquals((opened as? Target)?.formats ?: listOf(ArtFormat.OUTPUT), program.spec.into, program.spec.name)
            program.textures.clear()
            used = program
        }
        override fun drawFull(cut: IntArray?) {
            cut?.let { assertInside(it, assertNotNull(opened)) }
            draw(emptyList(), isCopied = false)
        }
        override fun draw(vertices: ArtVertices) {
            vertices as Vertices
            assertTrue(vertices.stream.count > 0)
            draw(vertices.stream.parts.toList(), vertices.isCopied)
        }

        private fun draw(parts: List<Int>, isCopied: Boolean) {
            val program = assertNotNull(used)
            assertEquals(program.spec.vertices, parts, program.spec.name)
            assertEquals(program.spec.isCopied, isCopied, program.spec.name)
            val text = program.spec.vertex + program.spec.fragment
            // каждое имя из текста задано
            for (name in uniforms(text, isTexture = true)) assertTrue(name in program.textures, "${program.spec.name}: нет картинки $name")
            for (name in uniforms(text, isTexture = false)) assertTrue(name in program.numbers, "${program.spec.name}: нет числа $name")
            val target = opened as? Target
            if (target != null) assertTrue(program.textures.values.none { it in target.parts }, "читает то, во что рисует")
            drawn++
        }

        private fun uniforms(text: String, isTexture: Boolean): List<String> =
            Regex("uniform (\\w+) ([^;]+);").findAll(text)
                .filter { (it.groupValues[1] == "sampler2D") == isTexture }
                .flatMap { it.groupValues[2].split(',') }
                .map { it.trim().substringBefore('[') }.toList()

        private fun assertInside(cut: IntArray, surface: ArtSurface) {
            assertTrue(cut[0] >= 0 && cut[1] >= 0 && cut[2] > 0 && cut[3] > 0, cut.toList().toString())
            assertTrue(cut[0] + cut[2] <= surface.width && cut[1] + cut[3] <= surface.height, cut.toList().toString())
        }

        override fun buildMipmaps(target: ArtTarget) {
            assertTrue(isFrame)
            close()
        }
    }

    private val points = SintelFace()

    private class Output(override val width: Int, override val height: Int) : ArtSurface

    private fun VomitArt.playThrough(gpu: Checked, width: Int, height: Int) {
        var waited = 0
        while (!prepare(width, height)) assertTrue(waited++ < 100 && !isBroken)
        restart()
        for (i in 0..149) {
            gpu.passes.clear()
            // второе лицо наполовину за краем
            val faces = listOf(points.face(1, i, shift = 0f), points.face(2, i, shift = width * .5f, down = height * .4f))
            draw(ArtFrame(Texture("camera"), Output(width, height), i * 33_000_000L), faces, i * 33_000_000L)
            assertEquals(listOf("room", "light", "film", "mask", "liquid", "surface", "blur", "blur", "output"), gpu.passes)
        }
    }

    @Test
    fun `проходы держат обещания при любом размере и виде`() {
        for (look in FaceLook.entries) for (isLight in listOf(false, true)) {
            val gpu = Checked()
            val art = VomitArt(look, isLight, gpu)
            // 1000×563 на два и на три не делятся: вырез у края вышел бы за картинку
            for ((width, height) in listOf(1920 to 1080, 1000 to 563, 1080 to 1920)) art.playThrough(gpu, width, height)
            assertTrue(gpu.drawn > 0)
            art.release()
            assertTrue(gpu.alive.isEmpty())
        }
    }

    @Test
    fun `чип не умеет — сломан и больше не собирается`() {
        val art = VomitArt(FaceLook.VOMIT, isLight = false, gpu = Checked(doesHalf = false))
        assertFalse(art.prepare(1920, 1080))
        assertTrue(art.isBroken)
        assertFalse(art.prepare(1920, 1080))
    }
}
