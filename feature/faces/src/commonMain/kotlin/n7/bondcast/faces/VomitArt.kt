package n7.bondcast.faces

/**
 * Рвота и радуга: [VomitScene] считает, где жидкость, здесь её рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет на лицах → плёнка на подбородке → маски рта → поле жидкости → её поверхность → размытая
 * высота → кадр: камера, поверх лицо с жидкостью, поверх капли.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class VomitArt(look: FaceLook, isLight: Boolean, gpu: ArtGpu, programs: VomitPrograms = VomitPrograms(isLight)) :
    SceneArt(gpu, programs) {

    override val lengthNs: Long = (VomitTimeline.LENGTH_S * 1e9).toLong()

    private val palette = if (look == FaceLook.RAINBOW) VomitPalette.RAINBOW else VomitPalette.NATURAL
    private val scene = VomitScene(palette.isStriped, isLight)
    private val sizes get() = scene.sizes

    private val copy = built(programs.copy)
    private val room = built(programs.room)
    private val light = built(programs.light)
    private val film = built(programs.film)
    private val dab = built(programs.dab)
    private val mask = built(programs.mask)
    private val segment = built(programs.segment)
    private val skin = built(programs.skin)
    private val surface = built(programs.surface)
    private val blur = built(programs.blur)
    private val picture = built(programs.picture)
    private val drop = built(programs.drop)

    // живут до конца
    private var isFilmTurned = false
    private lateinit var lightMap: ArtTarget
    private lateinit var filmA: ArtTarget
    private lateinit var filmB: ArtTarget
    private lateinit var segments: ArtVertices
    private lateinit var dabs: ArtVertices
    private lateinit var drops: ArtVertices
    private lateinit var mouth: ArtVertices
    private lateinit var tone: ArtVertices
    private lateinit var skinMesh: ArtVertices

    // зависят от размера кадра
    private lateinit var roomMap: ArtTarget
    private lateinit var maskMap: ArtTarget
    private lateinit var liquid: ArtTarget
    private lateinit var surfaceMap: ArtTarget
    private lateinit var blurA: ArtTarget
    private lateinit var blurB: ArtTarget

    private val cut = IntArray(4)
    private val farBelow = ArtStart.Clear(floatArrayOf(-.2f, 0f, .5f, 0f))

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        lightMap = gpu.target("light", VomitScene.FACES, 1, ArtFormat.HALF)
        filmA = gpu.target("film", VomitFilm.TILE * VomitScene.FACES, VomitFilm.TILE, ArtFormat.HALF)
        filmB = gpu.target("film", VomitFilm.TILE * VomitScene.FACES, VomitFilm.TILE, ArtFormat.HALF)
        val numbers = gpu.numbers(FaceMesh.triangles)
        segments = gpu.strips(scene.liquid.segments)
        dabs = gpu.strips(scene.film.dabs)
        drops = gpu.strips(scene.liquid.drops)
        mouth = gpu.triangles(scene.mouth.mouth)
        tone = gpu.triangles(scene.mouth.tone, numbers)
        skinMesh = gpu.triangles(scene.mouth.skin, numbers)
    }

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val s = sizes
        roomMap = sizedTarget("room", s.roomWidth, s.roomHeight, ArtFormat.BYTES, isMipmapped = true)
        maskMap = sizedTarget("mask", s.fieldWidth, s.fieldHeight, ArtFormat.BYTES)
        liquid = sizedTarget("liquid", s.fieldWidth, s.fieldHeight, ArtFormat.HALF, ArtFormat.HALF)
        yield(Unit)
        surfaceMap = sizedTarget("surface", s.fieldWidth, s.fieldHeight, ArtFormat.HALF)
        blurA = sizedTarget("blur", s.blurWidth, s.blurHeight, ArtFormat.HALF)
        blurB = sizedTarget("blur", s.blurWidth, s.blurHeight, ArtFormat.HALF)
    }

    override fun restart() {
        super.restart()
        scene.restart()
    }

    // ---------- кадр

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        gpu.drawRoom(room, frame.picture, roomMap)
        gpu.drawLight(light, roomMap, lightMap, scene.uniforms.cheeks, scene.lightShare.toFloat())
        val wet = drawFilm(clamp(dt, .001, .1))
        drawMask(t)
        drawLiquid(t, wet)
        drawSurface(t)
        drawPicture(t, frame)
    }

    private fun drawInBoxes(scale: Double, into: ArtSurface) {
        for (i in 0 until scene.boxes.count) {
            scene.boxes.cut(i, scale, cut)
            drawInside(cut, into)
        }
    }

    /** Двигает плёнку и добавляет новое; возвращает текстуру с результатом. */
    private fun drawFilm(dt: Double): ArtTexture {
        wipeStale()
        val from = if (isFilmTurned) filmB else filmA
        val to = if (isFilmTurned) filmA else filmB
        isFilmTurned = !isFilmTurned
        gpu.open(to, ArtStart.Overwrite)
        gpu.use(film)
        film.set("film", from.texture)
        film.set("noiseT", noise)
        film.set("dt", dt.toFloat())
        film.set4("grav", scene.uniforms.gravity)
        gpu.drawFull()
        if (scene.film.dabs.count > 0) {
            gpu.use(dab)
            gpu.draw(dabs)
        }
        return to.texture
    }

    private fun wipeStale() {
        val stale = scene.isTileStale
        for (slot in stale.indices) {
            if (!stale[slot]) continue
            stale[slot] = false
            cut[0] = slot * VomitFilm.TILE
            cut[1] = 0
            cut[2] = VomitFilm.TILE
            cut[3] = VomitFilm.TILE
            gpu.clear(filmA, cut)
            gpu.clear(filmB, cut)
        }
    }

    private fun drawMask(t: Double) {
        gpu.open(maskMap, nothing)
        gpu.use(mask)
        mask.setSize()
        if (VomitTimeline.queasy(t) > .01) for (f in scene.faces) {
            if (!f.isUsed || f.shown == 0.0) continue
            scene.mouth.fillTone(f, t)
            gpu.draw(tone)
        }
        if (scene.mouth.mouth.count > 0) gpu.draw(mouth)
    }

    /** Плёнка и все куски жидкости складываются в одно поле. */
    private fun drawLiquid(t: Double, wet: ArtTexture) {
        gpu.open(liquid, nothing)
        val drain = VomitTimeline.drain(t)
        if (t > VomitTimeline.READY && drain < 1) {
            gpu.use(skin)
            skin.setSize()
            skin.set("drain", drain.toFloat())
            skin.set("film", wet)
            skin.set("noiseT", noise)
            for (f in scene.faces) {
                if (!f.isUsed || f.shown == 0.0) continue
                scene.mouth.fillSkin(f)
                skin.set("tile", f.slot.toFloat())
                skin.set("S", f.size.toFloat())
                skin.set("shown", f.shown.toFloat())
                gpu.draw(skinMesh)
            }
        }
        if (scene.liquid.segments.count > 0) {
            gpu.use(segment)
            segment.setSize()
            segment.set("noiseT", noise)
            gpu.draw(segments)
        }
    }

    private fun drawSurface(t: Double) {
        farBelow.color[1] = (scene.biggest * .001).toFloat()
        gpu.open(surfaceMap, farBelow)
        gpu.use(surface)
        surface.set("A", liquid.texture)
        surface.set("B", liquid.second)
        surface.set("mask", maskMap.texture)
        surface.set("noiseT", noise)
        surface.set("px", 1f / sizes.fieldWidth, 1f / sizes.fieldHeight)
        surface.set("S0", scene.biggest.toFloat())
        surface.set("stripe", if (palette.isStriped) 1f else 0f)
        surface.set("time", t.toFloat())
        drawInBoxes(1.0 / sizes.cell, surfaceMap)

        val radius = (clamp(scene.biggest / 650, .5, 1.7) * 1.3).toFloat()
        drawBlur(surfaceMap, blurA, radius / sizes.blurWidth, 0f)
        drawBlur(blurA, blurB, 0f, radius / sizes.blurHeight)
    }

    private fun drawBlur(from: ArtTarget, to: ArtTarget, x: Float, y: Float) {
        gpu.open(to, ArtStart.Overwrite)
        gpu.use(blur)
        blur.set("src", from.texture)
        blur.set("d", x, y)
        gpu.drawFull()
    }

    private fun drawPicture(t: Double, frame: ArtFrame) {
        gpu.drawCamera(copy, frame)
        if (scene.boxes.count > 0) drawFaces(t, frame)
        if (scene.liquid.drops.count > 0) drawDrops(frame.picture)
    }

    private fun drawFaces(t: Double, frame: ArtFrame) {
        val u = scene.uniforms
        gpu.use(picture)
        picture.set("cam", frame.picture)
        picture.set("env", roomMap.texture)
        picture.set("surf", surfaceMap.texture)
        picture.set("mask", maskMap.texture)
        picture.set("blurT", blurB.texture)
        picture.set("lightT", lightMap.texture)
        picture.setPalette()
        picture.set("amount", VomitTimeline.fade(t).toFloat())
        picture.set("depths", VomitTimeline.depths(t).toFloat())
        picture.set("wet", VomitTimeline.wet(t).toFloat())
        picture.set("px", 1f / sizes.fieldWidth, 1f / sizes.fieldHeight)
        picture.set("mini", 1f / sizes.blurWidth, 1f / sizes.blurHeight)
        picture.set("faces", u.count)
        picture.set4("fO", u.origin)
        picture.set4("fA", u.axis)
        picture.set4("fJ", u.jaw)
        picture.set4("fK", u.lips)
        picture.set("slot", u.slots)
        drawInBoxes(1.0, frame.output)
    }

    private fun drawDrops(camera: ArtTexture) {
        gpu.use(drop)
        drop.set("cam", camera)
        drop.set("env", roomMap.texture)
        drop.set("noiseT", noise)
        drop.set("surf", surfaceMap.texture)
        drop.set("lightT", lightMap.texture)
        drop.setPalette()
        drop.set3("chunkC", palette.chunk)
        gpu.draw(drops)
    }

    private fun ArtProgram.setPalette() {
        setSize()
        val short = minOf(sizes.width, sizes.height).toFloat()
        set3("ramp", palette.ramp)
        set3("absorbK", palette.absorb)
        set("tintK", palette.tint)
        set("envK", short / sizes.width, short / sizes.height)
    }
}
