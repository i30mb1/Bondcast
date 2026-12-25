package n7.bondcast.faces

import n7.bondcast.logging.Log
import kotlin.math.min

/**
 * Рвота и радуга: [VomitScene] считает, где жидкость, здесь её рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет на лицах → плёнка на подбородке → маски рта → поле жидкости → её поверхность → размытая
 * высота → кадр: камера, поверх лицо с жидкостью, поверх капли.
 *
 * @param isLight вид попроще для слабых телефонов
 * @param gpu свой, не общий с другими эффектами: [release] отпустит в нём всё
 */
internal class VomitArt(look: FaceLook, isLight: Boolean, private val gpu: ArtGpu) : FaceArt {

    override val lengthNs: Long = (VomitTimeline.LENGTH_S * 1e9).toLong()
    override var isBroken: Boolean = false
        private set

    private val palette = when (look) {
        FaceLook.VOMIT -> VomitPalette.NATURAL
        FaceLook.RAINBOW -> VomitPalette.RAINBOW
    }
    private val scene = VomitScene(palette.isStriped, isLight)
    private val sizes get() = scene.sizes

    private val specs = VomitPrograms(isLight)
    private val built = specs.all.associateWith(gpu::program)
    private val copy = built.getValue(specs.copy)
    private val room = built.getValue(specs.room)
    private val light = built.getValue(specs.light)
    private val film = built.getValue(specs.film)
    private val dab = built.getValue(specs.dab)
    private val mask = built.getValue(specs.mask)
    private val segment = built.getValue(specs.segment)
    private val skin = built.getValue(specs.skin)
    private val surface = built.getValue(specs.surface)
    private val blur = built.getValue(specs.blur)
    private val picture = built.getValue(specs.picture)
    private val drop = built.getValue(specs.drop)
    private val programs = built.values

    // живут до конца
    private lateinit var noise: ArtTexture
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
    private val sizedTargets = ArrayList<ArtTarget>()

    private val steady = prepareSteady()
    private var sized = emptyList<Unit>().iterator()

    private val cut = IntArray(4)
    private val nothing = ArtStart.Clear()
    private val farBelow = ArtStart.Clear(floatArrayOf(-.2f, 0f, .5f, 0f))
    private var lastNs = NEVER

    // ---------- подготовка

    override fun prepare(width: Int, height: Int): Boolean {
        if (isBroken) return false
        try {
            if (width != sizes.width || height != sizes.height) {
                sizedTargets.forEach(gpu::release)
                sizedTargets.clear()
                scene.resize(width, height)
                sized = prepareSized()
            }
            return !steady.isWorking() && !sized.isWorking()
        } catch (e: Throwable) {
            // и нехватка памяти: поток общий с камерой
            Log.w(TAG, "эффект не собрался на ${gpu.name}", e)
            isBroken = true
            release()
            return false
        }
    }

    /** Делает следующую часть. */
    private fun Iterator<Unit>.isWorking(): Boolean = gpu.portion { hasNext().also { if (it) next() } }

    private fun prepareSteady() = iterator {
        gpu.start()
        val isAside = gpu.buildsAside
        for (program in programs) {
            program.submit()
            if (!isAside) program.finish()
            yield(Unit)
        }
        val tile = NoiseTile()
        while (!tile.fill(NOISE_ROWS)) yield(Unit)
        yield(Unit)
        // половинная точность, а не байты: вдоль струи шум сильно растянут, и на байтах видны ступени
        noise = gpu.texture(NoiseTile.SIDE, tile.levels())
        yield(Unit)
        makeSteady()
        yield(Unit)
        if (isAside) for (program in programs) {
            while (!program.isReady) yield(Unit)
            program.finish()
        }
    }

    private fun prepareSized() = iterator {
        val s = sizes
        roomMap = sizedTarget("room", s.roomWidth, s.roomHeight, ArtFormat.BYTES, isMipmapped = true)
        maskMap = sizedTarget("mask", s.fieldWidth, s.fieldHeight, ArtFormat.BYTES)
        liquid = sizedTarget("liquid", s.fieldWidth, s.fieldHeight, ArtFormat.HALF, ArtFormat.HALF)
        yield(Unit)
        surfaceMap = sizedTarget("surface", s.fieldWidth, s.fieldHeight, ArtFormat.HALF)
        blurA = sizedTarget("blur", s.blurWidth, s.blurHeight, ArtFormat.HALF)
        blurB = sizedTarget("blur", s.blurWidth, s.blurHeight, ArtFormat.HALF)
        yield(Unit)
    }

    private fun sizedTarget(name: String, width: Int, height: Int, vararg formats: ArtFormat, isMipmapped: Boolean = false) =
        gpu.target(name, width, height, *formats, isMipmapped = isMipmapped).also { sizedTargets += it }

    private fun makeSteady() {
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

    override fun restart() {
        scene.restart()
        lastNs = NEVER
    }

    override fun release() {
        sizedTargets.clear()
        gpu.release()
    }

    // ---------- кадр

    override fun draw(frame: ArtFrame, faces: List<ArtFace>, passedNs: Long) {
        val t = passedNs / 1e9
        val dt = if (lastNs == NEVER) FIRST_S else (passedNs - lastNs) / 1e9
        lastNs = passedNs
        scene.advance(faces, t, dt)
        gpu.begin()
        try {
            drawLight(frame.picture)
            val wet = drawFilm(clamp(dt, .001, .1))
            drawMask(t)
            drawLiquid(t, wet)
            drawSurface(t)
            drawPicture(t, frame)
        } finally {
            gpu.end()
        }
    }

    private fun inBoxes(scale: Double, into: ArtSurface) {
        for (i in 0 until scene.boxes.count) {
            scene.boxes.cut(i, scale, cut)
            // размер цели округлён, и вырез бывает на точку больше: GL лишнее отбросит, а Metal за такое роняет
            cut[2] = min(cut[2], into.width - cut[0])
            cut[3] = min(cut[3], into.height - cut[1])
            if (cut[2] > 0 && cut[3] > 0) gpu.drawFull(cut)
        }
    }

    private fun ArtProgram.setSize() = set("size", sizes.width.toFloat(), sizes.height.toFloat())

    private fun drawLight(camera: ArtTexture) {
        gpu.open(roomMap, ArtStart.Overwrite)
        gpu.use(room)
        room.set("cam", camera)
        room.set("px", 1f / roomMap.width, 1f / roomMap.height)
        gpu.drawFull()
        gpu.buildMipmaps(roomMap)

        gpu.open(lightMap, ArtStart.Keep)
        gpu.use(light, share = scene.lightShare.toFloat())
        light.set("env", roomMap.texture)
        light.set4("cheeks", scene.uniforms.cheeks)
        gpu.drawFull()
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
        inBoxes(1.0 / sizes.cell, surfaceMap)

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
        gpu.open(frame.output, ArtStart.Overwrite)
        gpu.use(copy)
        copy.set("cam", frame.picture)
        gpu.drawFull()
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
        inBoxes(1.0, frame.output)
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

    private companion object {
        const val TAG = "VomitArt"
        const val NEVER = -1L
        const val FIRST_S = 1.0 / 30

        /** Строк шума за кадр: на телефоне около миллисекунды. */
        const val NOISE_ROWS = 64
    }
}
