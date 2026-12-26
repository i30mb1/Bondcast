package n7.bondcast.faces

import kotlin.math.log2

/**
 * Злость: [RageScene] считает гримасу, пар и огонь, здесь их рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет по лицам → рельеф голов → гримаса каждого лица → зубы → тени дыма → дым и кольца → рога → кадр,
 * поверх искры и копоть.
 *
 * @param variant простой вид — для слабых телефонов: картинки мельче, клубов на треть меньше, зубы погрубее
 */
internal class RageArt(
    variant: ArtVariant,
    gpu: ArtGpu,
    programs: RagePrograms = RagePrograms(variant.isLight, hasHorns = LookPart.HORNS in variant.parts),
) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (RageTimeline.LENGTH_S * 1e9).toLong()

    private val isLight = variant.isLight
    private val scene = RageScene(isLight, variant.parts)
    private val headPoints = HeadShape()

    /** Во сколько раз картинка дыма мельче кадра. */
    private val rough = if (isLight) 4 else 3
    private val teethSide = if (isLight) 384 else 768
    private val hornPart = if (isLight) 2 else 1
    private val cut = IntArray(4)

    private val copy = built(programs.copy)
    private val room = built(programs.room)
    private val rows = built(programs.rows)
    private val head = built(programs.head)
    private val face = built(programs.face)
    private val teeth = built(programs.teeth)
    private val shade = built(programs.shade)
    private val smoke = built(programs.smoke)
    private val ring = built(programs.ring)
    /** null — рогов не выбрали, и ничего для них не собираем. */
    private val horn = programs.horn?.let(::built)
    private val picture = built(programs.picture)
    private val bit = built(programs.bit)

    // на весь показ
    private lateinit var puffLight: ArtTexture
    private lateinit var puffBody: ArtTexture

    /** Нижняя и верхняя челюсть. Подробные — одному лицу вблизи, в простом виде их нет вовсе. */
    private var fineJaws = emptyList<ArtVertices>()
    private lateinit var roughJaws: List<ArtVertices>
    private lateinit var hornMesh: ArtVertices
    private lateinit var hornColor: ArtTexture
    private lateinit var hornRelief: ArtTexture
    private lateinit var rowsMap: ArtTarget
    private lateinit var teethMap: ArtTarget
    private lateinit var headMesh: ArtVertices
    private lateinit var puffs: List<ArtVertices>
    private lateinit var rings: ArtVertices
    private lateinit var bits: ArtVertices

    // зависят от размера кадра
    private lateinit var roomMap: ArtTarget
    private lateinit var headMap: ArtTarget

    /** Два выхода: откуда взять кожу и рот; рельеф, складки, вены. */
    private lateinit var faceMap: ArtTarget
    private lateinit var smokeMap: ArtTarget
    private lateinit var shadeMap: ArtTarget
    private lateinit var hornMap: ArtTarget

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        rowsMap = gpu.target("rows", 4, RageScene.FACES, ArtFormat.HALF)
        teethMap = gpu.target("teeth", teethSide, teethSide, ArtFormat.BYTES, isMipmapped = true, hasDepth = true)
        headMesh = gpu.triangles(headPoints.vertices, gpu.numbers(headPoints.triangles))
        puffs = scene.faces.map { gpu.strips(it.smoke.stream) }
        rings = gpu.strips(scene.rings)
        bits = gpu.strips(scene.bits)
        // прочитать файл недолго: хватает кадра, где отправляем прошлую картинку
        puffLight = ready("smoke-light.bin", bands = 5, CLOUD_LEVELS)
        puffBody = ready("smoke-body.bin", bands = 2, CLOUD_LEVELS)
        if (horn != null) prepareHorn()
        val jaws = RageJaws(appFile("jaws.bin"))
        yield(Unit)
        if (isLight) jaws.skipFine()
        else fineJaws = List(2) {
            if (it > 0) yield(Unit)
            jaws.unpack()
            mesh(jaws.read())
        }
        // грубые впятеро меньше, им свой кадр не нужен
        roughJaws = List(2) {
            jaws.unpack()
            mesh(jaws.read())
        }
    }

    /** Полосы обеих картинок идут подряд, отправка — одна на всё: вместе они меньше одного клуба дыма. */
    private suspend fun SequenceScope<Unit>.prepareHorn() {
        val color = ReadyPicture(appFile("horn-color.bin"))
        val relief = ReadyPicture(appFile("horn-relief.bin"))
        yield(Unit)
        var bands = 0
        for (picture in listOf(color, relief)) while (!picture.fill()) if (++bands % HORN_BANDS == 0) yield(Unit)
        yield(Unit)
        hornColor = gpu.picture("horn-color.bin", color.width, color.height, color.pixels, HORN_LEVELS)
        hornRelief = gpu.picture("horn-relief.bin", relief.width, relief.height, relief.pixels, HORN_LEVELS)
        yield(Unit)
        hornMesh = mesh(readHorn(appFile("horn.bin")))
    }

    /** @param bands сколько полос за кадр: на телефоне полоса — миллисекунда-две. */
    private suspend fun SequenceScope<Unit>.ready(file: String, bands: Int, levels: Int): ArtTexture {
        val made = ReadyPicture(appFile(file))
        yield(Unit)
        while (!(1..bands).any { made.fill() }) yield(Unit)
        yield(Unit)
        return gpu.picture(file, made.width, made.height, made.pixels, levels)
    }

    private fun mesh(ready: ReadyMesh) = gpu.mesh(ready.vertices, gpu.numbers(ready.triangles))

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val size = RoomSize(width, height)
        roomMap = sizedTarget("room", size.width, size.height, ArtFormat.BYTES, isMipmapped = true)
        val headPart = if (isLight) 6 else 4
        headMap = sizedTarget("head", part(width, headPart), part(height, headPart), ArtFormat.HALF, hasDepth = true)
        shadeMap = sizedTarget("shade", part(width, SHADE), part(height, SHADE), ArtFormat.BYTES)
        val facePart = if (isLight) 3 else 2
        faceMap = sizedTarget("face", part(width, facePart), part(height, facePart), ArtFormat.HALF, ArtFormat.HALF)
        smokeMap = sizedTarget("smoke", part(width, rough), part(height, rough), ArtFormat.HALF, isMipmapped = true)
        if (horn == null) return
        hornMap = sizedTarget("horn", part(width, hornPart), part(height, hornPart), ArtFormat.BYTES, isMipmapped = true, hasDepth = true, isSmooth = true)
    }

    // ---------- кадр

    override fun restart() {
        super.restart()
        scene.restart()
    }

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        if (!scene.isPlaying) return gpu.drawCamera(copy, frame)
        gpu.drawRoom(room, frame.picture, roomMap)
        gpu.drawLightRows(rows, roomMap, rowsMap, scene.light, LAMP)
        gpu.drawHeads(head, headMesh, headMap, scene.faces, width, height) { headPoints.fill(it, it.screen, it.normals) }
        drawFaces()
        if (scene.hasTeeth) drawTeeth()
        drawShade()
        drawSmoke()
        if (scene.hasHorns) horn?.let { drawHorns(it, frame) }
        drawPicture(frame, t)
        if (scene.bits.count == 0) return
        gpu.use(bit)
        bit.setSize()
        gpu.draw(bits)
    }

    private fun drawFaces() {
        gpu.open(faceMap, nothing)
        gpu.use(face)
        face.setSize()
        face.set("noiseT", noise)
        face.set("env", roomMap.texture)
        face.set("vein", scene.mood.vein.toFloat())
        val u = scene.uniforms
        face.set2("rootK", u.roots)
        val kx = faceMap.width / width.toDouble()
        val ky = faceMap.height / height.toDouble()
        for (i in 0 until scene.count) {
            val f = scene.order[i]
            u.fill(f, scene.mood, scene.order, scene.count)
            face.set("middle", f.areaX.toFloat(), f.areaY.toFloat())
            face.set("shown", f.shown.toFloat())
            face.set4("rootAt", f.horns.roots)
            face.set("brow", f.across(BETWEEN_BROWS).toFloat(), f.down(BETWEEN_BROWS).toFloat())
            face.set4("other", u.others)
            face.set4("fO", u.place)
            face.set4("fA", u.axis)
            face.set4("fL", u.lips)
            face.set4("mA", u.mouth)
            face.set4("mB", u.roll)
            face.set4("fC", u.cheeks)
            face.set4("fN", u.nose)
            face.set4("fE", u.eyes)
            face.set2("eyeW", u.eyeWidth)
            face.set4("eyeH", u.eyeHeight)
            face.set2("drop", u.drop)
            face.set4("fH", u.head)
            face.set4("fB", f.brows.raw)
            face.set4("fV", f.veins.raw)
            face.set4("mood", u.mood)
            face.set4("stir", u.stir)
            cut.cover((f.areaX - f.size) * kx, (f.areaY - f.size) * ky, (f.areaX + f.size) * kx, (f.areaY + f.size) * ky, faceMap.width, faceMap.height)
            drawInside(cut, faceMap)
        }
    }

    private fun drawTeeth() {
        gpu.open(teethMap, nothing)
        gpu.use(teeth)
        teeth.set("noiseT", noise)
        teeth.set("lightT", rowsMap.texture)
        val u = scene.uniforms
        val jaws = if (isLight || scene.count > 1) roughJaws else fineJaws
        for (i in 0 until scene.count) {
            val f = scene.order[i]
            u.bite(f, scene.teethPart)
            teeth.set("slot", f.slot)
            teeth.set3("turn", u.turn)
            teeth.set("cell", u.cell[0], u.cell[1], u.cell[2])
            teeth.set("jaw", (-u.jaw * 1.25).toFloat(), RageJaws.HINGE.toFloat())
            gpu.draw(jaws[0])
            teeth.set("jaw", (u.jaw * .75).toFloat(), RageJaws.HINGE.toFloat())
            gpu.draw(jaws[1])
        }
        gpu.buildMipmaps(teethMap)
    }

    private fun drawShade() {
        gpu.open(shadeMap, nothing)
        gpu.use(shade)
        shade.setSize()
        shade.set("lamp", RagePuffs.LAMP[0].toFloat(), RagePuffs.LAMP[1].toFloat(), RagePuffs.LAMP[2].toFloat())
        drawPuffs({ all }) { shade.set("S", it.size.toFloat()) }
    }

    private fun drawSmoke() {
        gpu.open(smokeMap, nothing)
        gpu.use(smoke)
        smoke.setSize()
        smoke.set("rough", rough.toFloat())
        smoke.set("puffA", puffLight)
        smoke.set("puffB", puffBody)
        smoke.set("noiseT", noise)
        smoke.set("geo", headMap.texture)
        smoke.set("env", roomMap.texture)
        smoke.set("lightT", rowsMap.texture)
        val u = scene.uniforms
        drawPuffs({ visible }) {
            u.light(it, scene.mood)
            smoke.set("S", it.size.toFloat())
            smoke.set("slot", it.slot)
            smoke.set4("fire", u.fire)
            smoke.set4("blush", u.blush)
        }
        if (scene.rings.count > 0) {
            gpu.use(ring)
            ring.setSize()
            ring.set("noiseT", noise)
            ring.set("env", roomMap.texture)
            ring.set("lightT", rowsMap.texture)
            gpu.draw(rings)
        }
        // отсвет пламени в объективе берём из размытого дыма
        if (scene.mood.fire > 0) gpu.buildMipmaps(smokeMap)
    }

    /** @param many сколько записей лица рисовать. @param set его числа. */
    private inline fun drawPuffs(many: RagePuffs.() -> Int, set: (RageFace) -> Unit) {
        for (i in 0 until scene.count) {
            val f = scene.order[i]
            f.smoke.stream.count = f.smoke.many()
            if (f.smoke.stream.count == 0) continue
            set(f)
            gpu.draw(puffs[f.slot])
        }
    }

    private fun drawHorns(horn: ArtProgram, frame: ArtFrame) {
        gpu.open(hornMap, nothing)
        gpu.use(horn)
        horn.setSize()
        horn.set("colorT", hornColor)
        horn.set("reliefT", hornRelief)
        horn.set("noiseT", noise)
        horn.set("geo", headMap.texture)
        horn.set("env", roomMap.texture)
        horn.set("lightT", rowsMap.texture)
        horn.set("cam", frame.picture)
        val u = scene.uniforms
        for (i in 0 until scene.count) {
            val f = scene.order[i]
            val h = f.horns
            u.horns(f, scene.mood)
            horn.set3("ax", h.axes)
            horn.set("S", f.size.toFloat())
            horn.set("slot", f.slot)
            horn.set4("fire", u.hornFire)
            horn.set4("heat", u.hornHeat)
            for (n in 0..1) {
                val side = RageHorns.side(n)
                horn.set("life", f.shown.toFloat(), (f.seed * .37 + side * .2).toFloat())
                horn.set("root", h.rootX[n].toFloat(), h.rootY[n].toFloat(), (h.rootZ[n] - .035).toFloat())
                horn.set("form", (RageHorns.LENGTH * h.long * scene.mood.horns).toFloat(), (side * h.wide).toFloat())
                gpu.draw(hornMesh)
            }
        }
        gpu.buildMipmaps(hornMap)
    }

    private fun drawPicture(frame: ArtFrame, t: Double) {
        val u = scene.uniforms
        gpu.open(frame.output, ArtStart.Overwrite)
        gpu.use(picture)
        picture.set("cam", frame.picture)
        picture.set("env", roomMap.texture)
        picture.set("warpA", faceMap.texture)
        picture.set("warpB", faceMap.second)
        picture.set("geo", headMap.texture)
        picture.set("noiseT", noise)
        picture.set("smoke", smokeMap.texture)
        picture.set("shade", shadeMap.texture)
        picture.set("tile", teethMap.texture)
        picture.set("lightT", rowsMap.texture)
        // без рогов шейдер сюда не заглянет, но картинка у него быть обязана
        picture.set("horn", if (scene.hasHorns) hornMap.texture else noise)
        val glow = if (scene.hasHorns) RageHorns.heat(t, scene.mood.fire) else 0.0
        picture.set("hornK", if (scene.hasHorns) 1f else 0f, glow.toFloat(), log2(scene.biggest * .035 / hornPart).toFloat())
        picture.setSize()
        picture.set4("fO", u.faces)
        picture.set4("fA", u.axes)
        picture.set4("mouth", u.mouths)
        picture.set4("look", u.looks)
        picture.set4("fire", u.fires)
        picture.set4("wave", u.waves)
        picture.set4("teeth", u.teeth)
        picture.set4("shake", u.shake)
        picture.set4("flush", u.flush)
        picture.set4("sootK", u.soot)
        picture.set("whole", RageTimeline.shown(t).toFloat(), scene.biggest.toFloat(), scene.teethPart.toFloat(), teethSide.toFloat())
        gpu.drawFull()
    }

    private companion object {
        /** Сила света злости, см. [drawLightRows]. */
        val LAMP = floatArrayOf(1.9f, .24f, .32f, .95f)

        /** Во сколько раз тени дыма мельче кадра. */
        const val SHADE = 8
        const val CLOUD_LEVELS = 5
        const val HORN_LEVELS = 7
        const val HORN_BANDS = 8

        /** Точка сетки: голый лоб точно есть здесь. */
        const val BETWEEN_BROWS = 8
    }
}
