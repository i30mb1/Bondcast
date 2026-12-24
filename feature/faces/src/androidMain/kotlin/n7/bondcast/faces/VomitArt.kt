package n7.bondcast.faces

import android.opengl.GLES30
import android.util.Log
import n7.bondcast.overlay.ShaderFrame

/**
 * Рвота и радуга: [VomitScene] считает, где жидкость, здесь её рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет на лицах → плёнка на подбородке → маски рта → поле жидкости → её поверхность → размытая
 * высота → кадр: камера, поверх лицо с жидкостью, поверх капли.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class VomitArt(look: FaceLook, private val isLight: Boolean) : FaceArt {

    override val lengthNs: Long = (VomitTimeline.LENGTH_S * 1e9).toLong()
    override var isBroken: Boolean = false
        private set

    private val palette = when (look) {
        FaceLook.VOMIT -> VomitPalette.NATURAL
        FaceLook.RAINBOW -> VomitPalette.RAINBOW
    }
    private val scene = VomitScene(palette.isStriped, isLight)
    private val sizes get() = scene.sizes

    private val copy = GlProgram("copy", VomitShaders.FULL_VERTEX, VomitShaders.COPY)
    private val room = GlProgram("room", VomitShaders.FULL_VERTEX, VomitShaders.ROOM)
    private val light = GlProgram("light", VomitShaders.FULL_VERTEX, VomitShaders.LIGHT)
    private val film = GlProgram("film", VomitShaders.FULL_VERTEX, VomitShaders.FILM)
    private val dab = GlProgram("dab", VomitShaders.DAB_VERTEX, VomitShaders.DAB)
    private val mask = GlProgram("mask", VomitShaders.MASK_VERTEX, VomitShaders.MASK)
    private val segment = GlProgram("segment", VomitShaders.SEGMENT_VERTEX, VomitShaders.SEGMENT)
    private val skin = GlProgram("skin", VomitShaders.SKIN_VERTEX, VomitShaders.SKIN)
    private val surface = GlProgram("surface", VomitShaders.FULL_VERTEX, VomitShaders.SURFACE)
    private val blur = GlProgram("blur", VomitShaders.FULL_VERTEX, VomitShaders.BLUR)
    private val picture = GlProgram("picture", VomitShaders.PICTURE_VERTEX, VomitShaders.PICTURE)
    private val drop = GlProgram("drop", VomitShaders.DROP_VERTEX, VomitShaders.DROP)
    private val programs = listOf(copy, room, light, film, dab, mask, segment, skin, surface, blur, picture, drop)

    // живут, пока жив контекст
    private var noise = 0
    private var sampler = 0
    private var indices = 0
    private var nothing = 0
    private var isFilmTurned = false
    private lateinit var lightMap: GlTarget
    private lateinit var filmA: GlTarget
    private lateinit var filmB: GlTarget
    private lateinit var segments: GlVertices
    private lateinit var dabs: GlVertices
    private lateinit var drops: GlVertices
    private lateinit var mouth: GlVertices
    private lateinit var tone: GlVertices
    private lateinit var skinMesh: GlVertices
    private val steadyTargets = ArrayList<GlTarget>()
    private val vertices = ArrayList<GlVertices>()

    // зависят от размера кадра
    private lateinit var roomMap: GlTarget
    private lateinit var maskMap: GlTarget
    private lateinit var liquid: GlTarget
    private lateinit var surfaceMap: GlTarget
    private lateinit var blurA: GlTarget
    private lateinit var blurB: GlTarget
    private val sizedTargets = ArrayList<GlTarget>()

    private val steady = prepareSteady()
    private var sized = emptyList<Unit>().iterator()

    private val streams = with(scene) { listOf(liquid.segments, liquid.drops, film.dabs, mouth.mouth, mouth.tone, mouth.skin) }
    private val staging = floatBuffer(streams.maxOf { it.capacity * it.stride })
    private val cut = IntArray(4)
    private val surfaceClear = floatArrayOf(-.2f, 0f, .5f, 0f)
    private var lastNs = NEVER

    // ---------- подготовка

    override fun prepare(width: Int, height: Int): Boolean {
        if (isBroken) return false
        try {
            if (width != sizes.width || height != sizes.height) {
                sizedTargets.drop()
                scene.resize(width, height)
                sized = prepareSized()
            }
            return !steady.isWorking() && !sized.isWorking()
        } catch (e: Throwable) {
            // и нехватка памяти: поток общий с камерой
            Log.w(TAG, "эффект не собрался на ${GLES30.glGetString(GLES30.GL_RENDERER)}", e)
            isBroken = true
            release()
            return false
        }
    }

    /** Делает следующую часть. */
    private fun Iterator<Unit>.isWorking(): Boolean {
        dropGlErrors()
        if (!hasNext()) return false
        next()
        checkGl()
        return true
    }

    private fun prepareSteady() = iterator {
        check(canDrawHalfFloat()) { "нет рисования в половинной точности" }
        val isAside = hasExtension("GL_KHR_parallel_shader_compile")
        val header = VomitShaders.header(isLight)
        for (program in programs) {
            program.submit(header)
            if (!isAside) program.finish()
            yield(Unit)
        }
        val tile = NoiseTile()
        while (!tile.fill(NOISE_ROWS)) yield(Unit)
        yield(Unit)
        noise = upload(tile)
        yield(Unit)
        makeSteady()
        yield(Unit)
        if (isAside) for (program in programs) {
            while (!program.isCompiled()) yield(Unit)
            program.finish()
        }
    }

    private fun prepareSized() = iterator {
        val s = sizes
        roomMap = target("room", s.roomWidth, s.roomHeight, GLES30.GL_RGBA8, into = sizedTargets, isMipmapped = true)
        maskMap = target("mask", s.fieldWidth, s.fieldHeight, GLES30.GL_RGBA8, into = sizedTargets)
        liquid = target("liquid", s.fieldWidth, s.fieldHeight, GLES30.GL_RGBA16F, GLES30.GL_RGBA16F, into = sizedTargets)
        yield(Unit)
        surfaceMap = target("surface", s.fieldWidth, s.fieldHeight, GLES30.GL_RGBA16F, into = sizedTargets)
        blurA = target("blur", s.blurWidth, s.blurHeight, GLES30.GL_RGBA16F, into = sizedTargets)
        blurB = target("blur", s.blurWidth, s.blurHeight, GLES30.GL_RGBA16F, into = sizedTargets)
        yield(Unit)
    }

    private fun target(name: String, width: Int, height: Int, vararg formats: Int, into: MutableList<GlTarget>, isMipmapped: Boolean = false): GlTarget {
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return GlTarget(width, height, *formats, isMipmapped = isMipmapped).also {
            into += it
            it.check(name)
        }
    }

    private fun makeSteady() {
        lightMap = target("light", VomitScene.FACES, 1, GLES30.GL_RGBA16F, into = steadyTargets)
        filmA = target("film", VomitFilm.TILE * VomitScene.FACES, VomitFilm.TILE, GLES30.GL_RGBA16F, into = steadyTargets)
        filmB = target("film", VomitFilm.TILE * VomitScene.FACES, VomitFilm.TILE, GLES30.GL_RGBA16F, into = steadyTargets)
        // какая выборка у чужой текстуры камеры, мы не знаем
        sampler = newName(GLES30::glGenSamplers)
        GLES30.glSamplerParameteri(sampler, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glSamplerParameteri(sampler, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glSamplerParameteri(sampler, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glSamplerParameteri(sampler, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        indices = newName(GLES30::glGenBuffers)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, TRIANGLES * 2, FaceMesh.triangles.toBuffer(), GLES30.GL_STATIC_DRAW)
        nothing = newName(GLES30::glGenVertexArrays)
        segments = vertices(scene.liquid.segments, isInstanced = true)
        dabs = vertices(scene.film.dabs, isInstanced = true)
        drops = vertices(scene.liquid.drops, isInstanced = true)
        mouth = vertices(scene.mouth.mouth)
        tone = vertices(scene.mouth.tone, indices = indices)
        skinMesh = vertices(scene.mouth.skin, indices = indices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun vertices(stream: VertexStream, isInstanced: Boolean = false, indices: Int = 0) =
        GlVertices(stream, isInstanced, indices).also { vertices += it }

    /** Половинная точность, а не байты: вдоль струи шум сильно растянут, и на байтах видны ступени. */
    private fun upload(tile: NoiseTile): Int {
        val levels = tile.levels()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val texture = newTexture(NoiseTile.SIDE, NoiseTile.SIDE, GLES30.GL_RGBA16F, levels.size, GLES30.GL_REPEAT)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_ROWS, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_SKIP_PIXELS, 0)
        val through = floatBuffer(levels[0].size)
        for (i in levels.indices) {
            through.clear()
            through.put(levels[i]).flip()
            val side = NoiseTile.SIDE shr i
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, i, 0, 0, side, side, GLES30.GL_RGBA, GLES30.GL_FLOAT, through)
        }
        return texture
    }

    override fun restart() {
        scene.restart()
        lastNs = NEVER
    }

    override fun release() {
        programs.forEach { it.release() }
        vertices.forEach { it.release() }
        vertices.clear()
        steadyTargets.drop()
        sizedTargets.drop()
        GLES30.glDeleteTextures(1, intArrayOf(noise), 0)
        GLES30.glDeleteSamplers(1, intArrayOf(sampler), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(indices), 0)
        GLES30.glDeleteVertexArrays(1, intArrayOf(nothing), 0)
        noise = 0
        sampler = 0
        indices = 0
        nothing = 0
    }

    private fun MutableList<GlTarget>.drop() {
        forEach { it.release() }
        clear()
    }

    // ---------- кадр

    override fun draw(frame: ShaderFrame, faces: List<ArtFace>, passedNs: Long) {
        val t = passedNs / 1e9
        val dt = if (lastNs == NEVER) FIRST_S else (passedNs - lastNs) / 1e9
        lastNs = passedNs
        scene.advance(faces, t, dt)
        resetState()
        try {
            drawLight(frame.picture)
            val wet = drawFilm(clamp(dt, .001, .1))
            drawMask(t)
            drawLiquid(t, wet)
            drawSurface(t)
            drawPicture(t, frame)
        } finally {
            // этого хозяин за нами не вернёт
            GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            GLES30.glBindSampler(0, 0)
            GLES30.glBindVertexArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }
    }

    private fun resetState() {
        for (state in UNWANTED) GLES30.glDisable(state)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        for (i in 0 until UNITS) GLES30.glBindSampler(i, 0)
    }

    private fun bind(unit: Int, texture: Int, place: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(place, unit)
    }

    /** Программа на весь экран: вершины она считает сама. */
    private fun GlProgram.useFull() {
        use()
        GLES30.glBindVertexArray(nothing)
    }

    private fun triangle() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

    private fun inBoxes(scale: Double) {
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for (i in 0 until scene.boxes.count) {
            scene.boxes.cut(i, scale, cut)
            GLES30.glScissor(cut[0], cut[1], cut[2], cut[3])
            triangle()
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    private fun GlProgram.setSize() = GLES30.glUniform2f(this["size"], sizes.width.toFloat(), sizes.height.toFloat())

    private fun drawLight(camera: Int) {
        roomMap.open(isOverwritten = true)
        room.useFull()
        bind(0, camera, room["cam"])
        GLES30.glBindSampler(0, sampler)
        GLES30.glUniform2f(room["px"], 1f / roomMap.width, 1f / roomMap.height)
        triangle()
        GLES30.glBindSampler(0, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, roomMap.texture)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)

        lightMap.open(isOverwritten = false)
        light.useFull()
        bind(0, roomMap.texture, light["env"])
        GLES30.glUniform4fv(light["cheeks"], VomitScene.FACES, scene.uniforms.cheeks, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendColor(0f, 0f, 0f, scene.lightShare.toFloat())
        GLES30.glBlendFunc(GLES30.GL_CONSTANT_ALPHA, GLES30.GL_ONE_MINUS_CONSTANT_ALPHA)
        triangle()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Двигает плёнку и добавляет новое; возвращает текстуру с результатом. */
    private fun drawFilm(dt: Double): Int {
        wipeStale()
        val from = if (isFilmTurned) filmB else filmA
        val to = if (isFilmTurned) filmA else filmB
        isFilmTurned = !isFilmTurned
        to.open(isOverwritten = true)
        film.useFull()
        bind(0, from.texture, film["film"])
        bind(1, noise, film["noiseT"])
        GLES30.glUniform1f(film["dt"], dt.toFloat())
        GLES30.glUniform4fv(film["grav"], VomitScene.FACES, scene.uniforms.gravity, 0)
        triangle()
        val count = scene.film.dabs.count
        if (count > 0) {
            dab.use()
            dabs.upload(staging)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendEquation(GLES30.GL_MAX)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, count)
            GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        return to.texture
    }

    private fun wipeStale() {
        val stale = scene.isTileStale
        for (slot in stale.indices) {
            if (!stale[slot]) continue
            stale[slot] = false
            GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
            GLES30.glScissor(slot * VomitFilm.TILE, 0, VomitFilm.TILE, VomitFilm.TILE)
            filmA.open(isOverwritten = false)
            filmA.clear()
            filmB.open(isOverwritten = false)
            filmB.clear()
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        }
    }

    private fun drawMask(t: Double) {
        maskMap.open(isOverwritten = false)
        maskMap.clear()
        mask.use()
        mask.setSize()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glBlendEquation(GLES30.GL_MAX)
        if (VomitTimeline.queasy(t) > .01) for (f in scene.faces) {
            if (!f.isUsed || f.shown == 0.0) continue
            scene.mouth.fillTone(f, t)
            tone.upload(staging)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, TRIANGLES, GLES30.GL_UNSIGNED_SHORT, 0)
        }
        if (scene.mouth.mouth.count > 0) {
            mouth.upload(staging)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, scene.mouth.mouth.count)
        }
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Плёнка и все куски жидкости складываются в одно поле. */
    private fun drawLiquid(t: Double, wet: Int) {
        liquid.open(isOverwritten = false)
        liquid.clear()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        val drain = VomitTimeline.drain(t)
        if (t > VomitTimeline.READY && drain < 1) {
            skin.use()
            skin.setSize()
            GLES30.glUniform1f(skin["drain"], drain.toFloat())
            bind(0, wet, skin["film"])
            bind(1, noise, skin["noiseT"])
            for (f in scene.faces) {
                if (!f.isUsed || f.shown == 0.0) continue
                scene.mouth.fillSkin(f)
                skinMesh.upload(staging)
                GLES30.glUniform1f(skin["tile"], f.slot.toFloat())
                GLES30.glUniform1f(skin["S"], f.size.toFloat())
                GLES30.glUniform1f(skin["shown"], f.shown.toFloat())
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, TRIANGLES, GLES30.GL_UNSIGNED_SHORT, 0)
            }
        }
        val count = scene.liquid.segments.count
        if (count > 0) {
            segment.use()
            segment.setSize()
            bind(0, noise, segment["noiseT"])
            segments.upload(staging)
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, count)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawSurface(t: Double) {
        surfaceClear[1] = (scene.biggest * .001).toFloat()
        surfaceMap.open(isOverwritten = false)
        surfaceMap.clear(surfaceClear)
        surface.useFull()
        bind(0, liquid.texture, surface["A"])
        bind(1, liquid.second, surface["B"])
        bind(2, maskMap.texture, surface["mask"])
        bind(3, noise, surface["noiseT"])
        GLES30.glUniform2f(surface["px"], 1f / sizes.fieldWidth, 1f / sizes.fieldHeight)
        GLES30.glUniform1f(surface["S0"], scene.biggest.toFloat())
        GLES30.glUniform1f(surface["stripe"], if (palette.isStriped) 1f else 0f)
        GLES30.glUniform1f(surface["time"], t.toFloat())
        inBoxes(1.0 / sizes.cell)

        val radius = (clamp(scene.biggest / 650, .5, 1.7) * 1.3).toFloat()
        blur.useFull()
        blurA.open(isOverwritten = true)
        bind(0, surfaceMap.texture, blur["src"])
        GLES30.glUniform2f(blur["d"], radius / sizes.blurWidth, 0f)
        triangle()
        blurB.open(isOverwritten = true)
        bind(0, blurA.texture, blur["src"])
        GLES30.glUniform2f(blur["d"], 0f, radius / sizes.blurHeight)
        triangle()
    }

    private fun drawPicture(t: Double, frame: ShaderFrame) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame.target)
        GLES30.glViewport(0, 0, frame.width, frame.height)
        GLES30.glBindSampler(0, sampler)
        copy.useFull()
        bind(0, frame.picture, copy["cam"])
        triangle()
        if (scene.boxes.count > 0) drawFaces(t, frame.picture)
        if (scene.liquid.drops.count > 0) drawDrops(frame.picture)
    }

    private fun drawFaces(t: Double, camera: Int) {
        val u = scene.uniforms
        picture.useFull()
        bind(0, camera, picture["cam"])
        bind(1, roomMap.texture, picture["env"])
        bind(2, surfaceMap.texture, picture["surf"])
        bind(3, maskMap.texture, picture["mask"])
        bind(4, blurB.texture, picture["blurT"])
        bind(6, lightMap.texture, picture["lightT"])
        picture.setPalette()
        GLES30.glUniform1f(picture["amount"], VomitTimeline.fade(t).toFloat())
        GLES30.glUniform1f(picture["depths"], VomitTimeline.depths(t).toFloat())
        GLES30.glUniform1f(picture["wet"], VomitTimeline.wet(t).toFloat())
        GLES30.glUniform2f(picture["px"], 1f / sizes.fieldWidth, 1f / sizes.fieldHeight)
        GLES30.glUniform2f(picture["mini"], 1f / sizes.blurWidth, 1f / sizes.blurHeight)
        GLES30.glUniform1i(picture["faces"], u.count)
        GLES30.glUniform4fv(picture["fO"], VomitScene.FACES, u.origin, 0)
        GLES30.glUniform4fv(picture["fA"], VomitScene.FACES, u.axis, 0)
        GLES30.glUniform4fv(picture["fJ"], VomitScene.FACES, u.jaw, 0)
        GLES30.glUniform4fv(picture["fK"], VomitScene.FACES, u.lips, 0)
        GLES30.glUniform1iv(picture["slot"], VomitScene.FACES, u.slots, 0)
        inBoxes(1.0)
    }

    private fun drawDrops(camera: Int) {
        drop.use()
        drops.upload(staging)
        bind(0, camera, drop["cam"])
        bind(1, roomMap.texture, drop["env"])
        bind(2, noise, drop["noiseT"])
        bind(3, surfaceMap.texture, drop["surf"])
        bind(6, lightMap.texture, drop["lightT"])
        drop.setPalette()
        GLES30.glUniform3fv(drop["chunkC"], 3, palette.chunk, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ZERO, GLES30.GL_ONE)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, scene.liquid.drops.count)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun GlProgram.setPalette() {
        setSize()
        val short = minOf(sizes.width, sizes.height).toFloat()
        GLES30.glUniform3fv(this["ramp"], 6, palette.ramp, 0)
        GLES30.glUniform3fv(this["absorbK"], 1, palette.absorb, 0)
        GLES30.glUniform1f(this["tintK"], palette.tint)
        GLES30.glUniform2f(this["envK"], short / sizes.width, short / sizes.height)
    }

    private companion object {
        const val TAG = "VomitArt"
        const val NEVER = -1L
        const val FIRST_S = 1.0 / 30

        /** Строк шума за кадр: на телефоне около миллисекунды. */
        const val NOISE_ROWS = 64
        const val UNITS = 7
        val TRIANGLES = FaceMesh.triangles.size
        val UNWANTED = intArrayOf(
            GLES30.GL_DEPTH_TEST, GLES30.GL_STENCIL_TEST, GLES30.GL_CULL_FACE, GLES30.GL_BLEND, GLES30.GL_SCISSOR_TEST,
            GLES30.GL_POLYGON_OFFSET_FILL, GLES30.GL_SAMPLE_ALPHA_TO_COVERAGE, GLES30.GL_SAMPLE_COVERAGE, GLES30.GL_RASTERIZER_DISCARD,
        )
    }
}
