package n7.bondcast.faces

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/** Проходы эффекта на OpenGL ES 3.0. Живёт в одном контексте. */
internal class GlArtGpu : ArtGpu {

    private val programs = ArrayList<GlProgram>()
    private val targets = ArrayList<GlTarget>()
    private val vertices = ArrayList<GlVertices>()
    private val textures = ArrayList<GlTexture>()
    private val numbers = ArrayList<GlNumbers>()

    /** Вершин нет: их считает шейдер. */
    private var nothing = 0

    /** Сюда влезет любой поток. */
    private var through: FloatBuffer = floatBuffer(0)

    /** Открытая картинка, если после прохода с ней есть что сделать. */
    private var opened: GlTarget? = null

    override val name: String get() = GLES30.glGetString(GLES30.GL_RENDERER).orEmpty()

    /** Есть, пока собираются программы и сам драйвер в стороне не умеет. */
    private var aside: GlAside? = null

    override val buildsAside: Boolean get() = aside != null || hasExtension("GL_KHR_parallel_shader_compile")

    // ---------- сборка

    override fun start() {
        check(canDrawHalfFloat()) { "нет рисования в половинной точности" }
        nothing = newName(GLES30::glGenVertexArrays)
        if (!buildsAside) aside = GlAside.open()
    }

    override fun portion(work: () -> Boolean): Boolean {
        dropGlErrors()
        return work().also {
            if (it) checkGl()
            if (aside != null && programs.all { program -> program.isFinished }) closeAside()
        }
    }

    private fun closeAside() {
        aside?.close()
        aside = null
    }

    override fun program(spec: ProgramSpec): ArtProgram = GlProgram(spec) { aside }.also { programs += it }

    override fun target(
        name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean, hasDepth: Boolean, isRepeated: Boolean,
        isSmooth: Boolean,
    ): ArtTarget {
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return GlTarget(width, height, *formats, isMipmapped = isMipmapped, hasDepth = hasDepth, isRepeated = isRepeated, isSmooth = isSmooth).also {
            targets += it
            it.check(name)
        }
    }

    override fun texture(side: Int, levels: List<FloatArray>): ArtTexture {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val texture = GlTexture(newTexture(side, side, GLES30.GL_RGBA16F, levels.size, GLES30.GL_REPEAT))
        textures += texture
        val through = floatBuffer(levels[0].size)
        for (i in levels.indices) load(i, side shr i, side shr i, levels[i], through)
        return texture
    }

    override fun table(name: String, width: Int, height: Int, points: FloatArray): ArtTexture {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val texture = GlTexture(newTexture(width, height, GLES30.GL_RGBA16F, levels = 1, GLES30.GL_CLAMP_TO_EDGE))
        textures += texture
        load(0, width, height, points, floatBuffer(width * height * 4))
        return texture
    }

    override fun picture(name: String, width: Int, height: Int, pixels: ByteArray, levels: Int): ArtTexture {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val texture = GlTexture(newTexture(width, height, GLES30.GL_RGBA8, levels, GLES30.GL_CLAMP_TO_EDGE))
        textures += texture
        readInRow()
        val through = ByteBuffer.allocateDirect(width * height * 4).also { it.put(pixels, 0, width * height * 4).flip() }
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, through)
        if (levels > 1) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        return texture
    }

    /** В только что созданную картинку. */
    private fun load(level: Int, width: Int, height: Int, points: FloatArray, through: FloatBuffer) {
        readInRow()
        through.clear()
        through.put(points, 0, width * height * 4).flip()
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, level, 0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_FLOAT, through)
    }

    /** Точки для картинки лежат подряд: хозяин мог оставить другое. */
    private fun readInRow() {
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_ROWS, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_PIXELS, 0)
    }

    override fun numbers(triangles: ShortArray): ArtNumbers = GlNumbers(triangles).also { numbers += it }

    override fun strips(stream: VertexStream): ArtVertices = add(GlVertices(stream, isCopied = true, numbers = null))

    override fun triangles(stream: VertexStream, numbers: ArtNumbers?): ArtVertices =
        add(GlVertices(stream, isCopied = false, numbers = numbers as GlNumbers?))

    override fun mesh(stream: VertexStream, numbers: ArtNumbers): ArtVertices =
        GlVertices(stream, isCopied = false, numbers = numbers as GlNumbers, isSteady = true).also { vertices += it }

    private fun add(made: GlVertices): ArtVertices {
        vertices += made
        if (made.size > through.capacity()) through = floatBuffer(made.size)
        return made
    }

    override fun release(target: ArtTarget) {
        if (targets.remove(target)) (target as GlTarget).release()
    }

    override fun release() {
        closeAside()
        programs.forEach { it.release() }
        vertices.forEach { it.release() }
        targets.forEach { it.release() }
        textures.forEach { it.release() }
        numbers.forEach { it.release() }
        vertices.clear()
        targets.clear()
        textures.clear()
        numbers.clear()
        GLES30.glDeleteVertexArrays(1, intArrayOf(nothing), 0)
        nothing = 0
    }

    // ---------- кадр

    override fun begin() {
        for (state in UNWANTED) GLES30.glDisable(state)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glDepthMask(true)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glFrontFace(GLES30.GL_CW)
        GLES30.glCullFace(GLES30.GL_BACK)
        opened = null
        for (i in 0 until UNITS) GLES30.glBindSampler(i, 0)
    }

    /** Остальное хозяин ставит сам. */
    override fun end() {
        close()
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glFrontFace(GLES30.GL_CCW)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    override fun open(surface: ArtSurface, start: ArtStart) {
        close()
        when (surface) {
            is GlTarget -> surface.open(isOverwritten = start == ArtStart.Overwrite)
            is GlOutput -> surface.open()
            else -> error("чужая картинка")
        }
        if (surface !is GlTarget) return
        if (start is ArtStart.Clear) surface.clear(start.color)
        if (surface.hasDepth) surface.clearDepth()
        opened = surface
    }

    private fun close() {
        opened?.close()
        opened = null
    }

    override fun clear(target: ArtTarget, cut: IntArray) {
        close()
        (target as GlTarget).open(isOverwritten = false)
        inside(cut) { target.clear() }
    }

    override fun use(program: ArtProgram, share: Float) {
        program as GlProgram
        program.use()
        blend(program.spec.blend, share)
        turn(GLES30.GL_DEPTH_TEST, program.spec.depth == ArtDepth.NEAREST)
        turn(GLES30.GL_CULL_FACE, program.spec.isOneSided)
    }

    private fun turn(state: Int, isOn: Boolean) = if (isOn) GLES30.glEnable(state) else GLES30.glDisable(state)

    private fun blend(blend: ArtBlend, share: Float) {
        if (blend == ArtBlend.NONE) return GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(if (blend == ArtBlend.MAX) GLES30.GL_MAX else GLES30.GL_FUNC_ADD)
        when (blend) {
            ArtBlend.MIX -> {
                GLES30.glBlendColor(0f, 0f, 0f, share)
                GLES30.glBlendFunc(GLES30.GL_CONSTANT_ALPHA, GLES30.GL_ONE_MINUS_CONSTANT_ALPHA)
            }
            ArtBlend.OVER ->
                GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ZERO, GLES30.GL_ONE)
            ArtBlend.LAYER -> GLES30.glBlendFuncSeparate(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ZERO, GLES30.GL_ONE)
            ArtBlend.PAINT -> GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            ArtBlend.GLOW -> GLES30.glBlendFuncSeparate(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_COLOR, GLES30.GL_ZERO, GLES30.GL_ONE)
            else -> GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        }
    }

    override fun drawFull(cut: IntArray?) {
        GLES30.glBindVertexArray(nothing)
        if (cut == null) triangle() else inside(cut, ::triangle)
    }

    private fun triangle() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

    private inline fun inside(cut: IntArray, work: () -> Unit) {
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glScissor(cut[0], cut[1], cut[2], cut[3])
        work()
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    override fun draw(vertices: ArtVertices) = (vertices as GlVertices).draw(through)

    override fun buildMipmaps(target: ArtTarget) {
        close()
        (target as GlTarget).buildMipmaps()
    }

    private companion object {
        /** Больше картинок сразу программам не обещают, см. [ProgramSpec]. */
        const val UNITS = 16
        val UNWANTED = intArrayOf(
            GLES30.GL_DEPTH_TEST, GLES30.GL_STENCIL_TEST, GLES30.GL_CULL_FACE, GLES30.GL_BLEND, GLES30.GL_SCISSOR_TEST,
            GLES30.GL_POLYGON_OFFSET_FILL, GLES30.GL_SAMPLE_ALPHA_TO_COVERAGE, GLES30.GL_SAMPLE_COVERAGE, GLES30.GL_RASTERIZER_DISCARD,
        )
    }
}
