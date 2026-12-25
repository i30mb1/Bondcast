package n7.bondcast.faces

import kotlin.math.pow

/**
 * Золотая маска: [MidasScene] считает, где золото, здесь его рисует видеочип.
 *
 * Порядок проходов: маленькая камера → комната для отражений → плитки каждого лица (объём, яркость, толщина золота, наклоны) → нормали золота
 * на экране и капли → его свет вокруг → кадр: камера, поверх золото.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class MidasArt(isLight: Boolean, gpu: ArtGpu, programs: MidasPrograms = MidasPrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (MidasTimeline.LENGTH_S * 1e9).toLong()

    private val scene = MidasScene(isLight)
    private val flow = MidasFlow()
    private val sizes get() = scene.sizes

    private val copy = built(programs.copy)
    private val room = built(programs.room)
    private val shape = built(programs.shape)
    private val capture = built(programs.capture)
    private val blur = built(programs.blur)
    private val film = built(programs.film)
    private val bump = built(programs.bump)
    private val mirror = built(programs.mirror)
    private val metal = built(programs.metal)
    private val drop = built(programs.drop)
    private val glow = built(programs.glow)
    private val picture = built(programs.picture)

    /** Картинки одного лица. */
    private class Tiles(gpu: ArtGpu, sizes: MidasSizes) {
        val shape = gpu.target("shape", MidasSizes.SHAPE, MidasSizes.SHAPE, ArtFormat.HALF, isMipmapped = true)
        val light = gpu.target("light", sizes.relief, sizes.relief, ArtFormat.HALF, isMipmapped = true)
        val film = gpu.target("film", sizes.film, sizes.film, ArtFormat.HALF)
        val bump = gpu.target("bump", sizes.relief, sizes.relief, ArtFormat.HALF)
    }

    // на весь показ
    private val tiles = ArrayList<Tiles>()
    private lateinit var flowMap: ArtTexture
    private lateinit var shapeBlur: ArtTarget
    private lateinit var mirrorMap: ArtTarget
    private lateinit var surface: ArtVertices
    private lateinit var threads: ArtVertices

    // зависят от размера кадра
    private lateinit var roomMap: ArtTarget
    private lateinit var metalMap: ArtTarget
    private lateinit var glowMap: ArtTarget
    private lateinit var glowBlur: ArtTarget
    private lateinit var far: ArtTarget
    private lateinit var farBlur: ArtTarget

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        with(flow) { prepare() }
        flowMap = gpu.table("flow", MidasFlow.SIDE, MidasFlow.SIDE, flow.data.raw)
        yield(Unit)
        shapeBlur = gpu.target("shape blur", MidasSizes.SHAPE, MidasSizes.SHAPE, ArtFormat.HALF)
        mirrorMap = gpu.target("mirror", sizes.mirror, sizes.mirror, ArtFormat.HALF, isMipmapped = true)
        surface = gpu.triangles(scene.surface, gpu.numbers(MidasMesh.triangles))
        threads = gpu.strips(scene.drips.threads)
        while (tiles.size < MidasScene.FACES) {
            yield(Unit)
            repeat(2) { tiles += Tiles(gpu, sizes) }
        }
    }

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val s = sizes
        roomMap = sizedTarget("room", s.room.width, s.room.height, ArtFormat.BYTES, isMipmapped = true)
        metalMap = sizedTarget("metal", s.metalWidth, s.metalHeight, ArtFormat.HALF, ArtFormat.HALF, hasDepth = true)
        yield(Unit)
        glowMap = sizedTarget("glow", s.glowWidth, s.glowHeight, ArtFormat.HALF)
        glowBlur = sizedTarget("glow blur", s.glowWidth, s.glowHeight, ArtFormat.HALF)
        far = sizedTarget("far", s.farWidth, s.farHeight, ArtFormat.HALF)
        farBlur = sizedTarget("far blur", s.farWidth, s.farHeight, ArtFormat.HALF)
    }

    // ---------- кадр

    override fun restart() {
        super.restart()
        scene.restart()
    }

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        if (scene.uniforms.count > 0) {
            gpu.drawRoom(room, frame.picture, roomMap)
            drawMirror(t)
            for (f in scene.faces) if (f.isUsed && f.shown > 0) drawTiles(f, t, frame.picture)
            drawMetal(t)
            drawGlow(t)
        }
        gpu.drawCamera(copy, frame)
        if (scene.uniforms.count > 0) drawGold(t, frame)
    }

    private fun drawMirror(t: Double) {
        val u = scene.uniforms
        gpu.open(mirrorMap, ArtStart.Overwrite)
        gpu.use(mirror)
        mirror.set("env", roomMap.texture)
        mirror.set("cheeks", u.cheeks[0], u.cheeks[1], u.cheeks[2], u.cheeks[3])
        mirror.set("drift", MidasTimeline.drift(t).toFloat())
        mirror.set("at", u.origin[0] / width, 1 - u.origin[1] / height)
        gpu.drawFull()
        gpu.buildMipmaps(mirrorMap)
    }

    /** Всё, что живёт в плитке лица. */
    private fun drawTiles(f: MidasFace, t: Double, camera: ArtTexture) {
        val it = tiles[f.slot]
        scene.fillSurface(f)
        gpu.open(it.shape, nothing)
        gpu.use(shape)
        gpu.draw(surface)
        if (!f.isCaught || !f.isCaptured) {
            gpu.open(it.light, ArtStart.Keep)
            // среднее по нескольким кадрам: меньше шума и смаза
            gpu.use(capture, if (f.isCaptured) .30f else 1f)
            capture.set("cam", camera)
            gpu.draw(surface)
            gpu.buildMipmaps(it.light)
            f.isCaptured = true
        }
        drawBlur(it.shape, shapeBlur, it.shape, .60, MidasSizes.SHAPE, MidasSizes.SHAPE)
        gpu.buildMipmaps(it.shape)

        val solid = MidasTimeline.solid(t).toFloat()
        gpu.open(it.film, ArtStart.Overwrite)
        gpu.use(film)
        film.set("flow", flowMap)
        film.set("noiseT", noise)
        film.set("t", t.toFloat())
        film.set("phase", MidasTimeline.flow(t).toFloat())
        film.set("solid", solid)
        film.set("side", if (f.slot % 2 == 0) 1f else -1f)
        film.set("shown", f.shown.toFloat())
        film.set("pour", flow.pourX.toFloat(), flow.pourY.toFloat(), f.stream.toFloat())
        film.set("lids", MidasTimeline.leftLid(t).toFloat(), MidasTimeline.rightLid(t).toFloat())
        gpu.drawFull()

        gpu.open(it.bump, ArtStart.Overwrite)
        gpu.use(bump)
        bump.set("film", it.film.texture)
        bump.set("cap", it.light.texture)
        bump.set("pos", it.shape.texture)
        bump.set("px", 1f / sizes.film, 1f / sizes.relief)
        bump.set("relief", .30f + .70f * solid)
        gpu.drawFull()
    }

    private fun drawBlur(from: ArtTarget, through: ArtTarget, to: ArtTarget, radius: Double, width: Int, height: Int) {
        drawBlur(from, through, (radius / width).toFloat(), 0f)
        drawBlur(through, to, 0f, (radius / height).toFloat())
    }

    private fun drawBlur(from: ArtTarget, to: ArtTarget, x: Float, y: Float) {
        gpu.open(to, ArtStart.Overwrite)
        gpu.use(blur)
        blur.set("src", from.texture)
        blur.set("d", x, y)
        gpu.drawFull()
    }

    /** Нормали золота на экране: лица, потом потёки и капли. */
    private fun drawMetal(t: Double) {
        gpu.open(metalMap, nothing)
        gpu.use(metal)
        metal.setSize()
        metal.set("tone", (MidasTimeline.solid(t) * .85 + .15).toFloat())
        val ring = MidasTimeline.ring(t)
        metal.set(
            "ding", (flow.pourX / MidasMesh.TILE + .5).toFloat(), (flow.pourY / MidasMesh.TILE + .5).toFloat(), (.02 + 1.05 * ring).toFloat(),
            if (t < MidasTimeline.DING) 0f else (1 - ring).pow(1.3).toFloat(),
        )
        for (f in scene.faces) {
            if (!f.isUsed || f.shown == 0.0) continue
            val it = tiles[f.slot]
            scene.fillSurface(f)
            metal.set("pos", it.shape.texture)
            metal.set("bump", it.bump.texture)
            metal.set("film", it.film.texture)
            metal.set("cap", it.light.texture)
            metal.set("C", f.centre[0].toFloat(), f.centre[1].toFloat(), f.size.toFloat())
            gpu.draw(surface)
        }
        if (scene.drips.threads.count == 0) return
        gpu.use(drop)
        drop.setSize()
        gpu.draw(threads)
    }

    private fun ArtProgram.setGold(t: Double) {
        set("A", metalMap.texture)
        set("B", metalMap.second)
        set("room", mirrorMap.texture)
        setSize()
        set4("fO", scene.uniforms.origin)
        set("faces", scene.uniforms.count)
        set("sweep", MidasTimeline.sweep(t).toFloat())
        set("sweepOn", MidasTimeline.sweepOn(t).toFloat())
    }

    private fun drawGlow(t: Double) {
        val s = sizes
        gpu.open(glowMap, ArtStart.Overwrite)
        gpu.use(glow)
        glow.setGold(t)
        glow.set("px", 1f / s.glowWidth, 1f / s.glowHeight)
        gpu.drawFull()
        val k = scene.uniforms.origin[2] / 650.0
        drawBlur(glowMap, glowBlur, glowMap, 1.1 * k, s.glowWidth, s.glowHeight)
        drawBlur(glowMap, far, 0f, 0f)
        drawBlur(far, farBlur, far, 1.6 * k, s.farWidth, s.farHeight)
        drawBlur(far, farBlur, far, 2.6 * k, s.farWidth, s.farHeight)
    }

    private fun drawGold(t: Double, frame: ArtFrame) {
        val u = scene.uniforms
        gpu.use(picture)
        picture.set("cam", frame.picture)
        picture.setGold(t)
        picture.set("mini", glowMap.texture)
        picture.set("wide", far.texture)
        picture.set("env", roomMap.texture)
        picture.set4("cheeks", u.cheeks)
        picture.set2("brow", u.brows)
        picture.set4("eyes", u.eyes)
        picture.set4("gaze", u.gaze)
        picture.set4("box", u.box)
        picture.set("key", .16f)
        picture.set("shutter", u.smearX.toFloat(), u.smearY.toFloat())
        drawInside(u.cut, frame.output)
    }
}
