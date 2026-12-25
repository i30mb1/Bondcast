package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Рыдания: лицо морщится и вопит, из глаз бьют две струи. Расчёт — в [CryScene], здесь его рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет на лицах → комната для отражений → рельеф голов → складки кожи → вода, слитая из отрезков →
 * кадр: вода преломляет, под ней лицо с усиленными эмоциями → капли, стекло и пузырь.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class CryArt(isLight: Boolean, gpu: ArtGpu, programs: CryPrograms = CryPrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (CryTimeline.LENGTH_S * 1e9).toLong()

    private val scene = CryScene()
    private val headPoints = HeadShape(top = 1.2, side = .30, hasBody = false)

    private val copy = built(programs.copy)
    private val room = built(programs.room)
    private val rows = built(programs.rows)
    private val mirror = built(programs.mirror)
    private val head = built(programs.head)
    private val folds = built(programs.folds)
    private val blob = built(programs.blob)
    private val picture = built(programs.picture)
    private val drop = built(programs.drop)

    // на весь показ
    private lateinit var rowsMap: ArtTarget
    private lateinit var mirrorMap: ArtTarget
    private lateinit var headMesh: ArtVertices
    private lateinit var blobs: ArtVertices
    private lateinit var drops: ArtVertices
    private val mirrorSide = if (isLight) 64 else 128

    /** Во сколько раз складки и вода меньше кадра. */
    private val coarse = if (isLight) 3 else 2

    // зависят от размера кадра
    private lateinit var roomMap: ArtTarget
    private lateinit var headMap: ArtTarget
    private lateinit var foldsMap: ArtTarget
    private lateinit var waterMap: ArtTarget

    private val smoothSkin: ArtStart = ArtStart.Clear(floatArrayOf(0f, 0f, 1f, 0f))
    private val others = FloatArray(12)

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        rowsMap = gpu.target("rows", 4, CryScene.FACES, ArtFormat.HALF)
        mirrorMap = gpu.target("mirror", mirrorSide, mirrorSide, ArtFormat.HALF, isMipmapped = true)
        headMesh = gpu.triangles(headPoints.vertices, gpu.numbers(headPoints.triangles))
        yield(Unit)
        blobs = gpu.strips(scene.water.blobs)
        drops = gpu.strips(scene.water.drops)
    }

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val size = RoomSize(width, height)
        roomMap = sizedTarget("room", size.width, size.height, ArtFormat.BYTES, isMipmapped = true)
        headMap = sizedTarget("head", part(width, 4), part(height, 4), ArtFormat.HALF, hasDepth = true)
        foldsMap = sizedTarget("folds", part(width, coarse), part(height, coarse), ArtFormat.HALF)
        waterMap = sizedTarget("water", part(width, coarse), part(height, coarse), ArtFormat.HALF)
    }

    private fun part(side: Int, k: Int) = max(1, (side / k.toDouble()).roundToInt())

    // ---------- кадр

    override fun restart() {
        super.restart()
        scene.restart()
    }

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        if (!scene.isPlaying) return gpu.drawCamera(copy, frame)
        gpu.drawRoom(room, frame.picture, roomMap)
        gpu.drawLightRows(rows, roomMap, rowsMap, scene.light)
        drawMirror()
        gpu.drawHeads(head, headMesh, headMap, scene.faces, width, height) { headPoints.fill(it, it.moved, it.normals) }
        drawFolds(t)
        if (scene.water.blobs.count > 0) drawWater()
        drawPicture(frame, t)
        if (scene.water.drops.count > 0) drawDrops(frame.picture)
    }

    private fun drawMirror() {
        gpu.open(mirrorMap, ArtStart.Overwrite)
        gpu.use(mirror)
        mirror.set("env", roomMap.texture)
        mirror.set("lightT", rowsMap.texture)
        mirror.set("slot", scene.near.slot)
        mirror.set("at", (scene.near.headX / width).toFloat(), (1 - scene.near.headY / height).toFloat())
        gpu.drawFull()
        gpu.buildMipmaps(mirrorMap)
    }

    private fun drawFolds(t: Double) {
        gpu.open(foldsMap, smoothSkin)
        folds.use(t)
        folds.set("geo", headMap.texture)
        for (i in 0 until scene.count) {
            val f = scene.order[i]
            folds.setFace(f)
            scene.boundFolds(f, foldsMap)
            drawInside(scene.cut, foldsMap)
        }
    }

    private fun drawWater() {
        gpu.open(waterMap, nothing)
        gpu.use(blob)
        blob.setSize()
        blob.set("noiseT", noise)
        gpu.draw(blobs)
    }

    /** Близкое лицо и вся вода — одним рисованием на весь кадр; остальные лица — поверх, каждое на своём месте. */
    private fun drawPicture(frame: ArtFrame, t: Double) {
        gpu.open(frame.output, ArtStart.Overwrite)
        picture.use(t)
        picture.set("cam", frame.picture)
        picture.set("folds", foldsMap.texture)
        picture.set("wet", waterMap.texture)
        picture.set("room", mirrorMap.texture)
        picture.set("nearS", scene.near.size.toFloat())
        val hasWater = if (scene.water.blobs.count > 0) 1f else 0f
        for (i in scene.count - 1 downTo 0) {
            val f = scene.order[i]
            val isNear = f === scene.near
            picture.setFace(f)
            picture.set("gate", hasWater, CryTimeline.wet(t).toFloat(), if (isNear) 0f else 1f)
            if (isNear) {
                gpu.drawFull()
            } else {
                scene.boundFace(f, frame.output)
                drawInside(scene.cut, frame.output)
            }
        }
    }

    private fun drawDrops(camera: ArtTexture) {
        gpu.use(drop)
        drop.setSize()
        drop.set("cam", camera)
        drop.set("env", roomMap.texture)
        drop.set("room", mirrorMap.texture)
        drop.set("noiseT", noise)
        drop.set("lightT", rowsMap.texture)
        drop.set("slot", scene.near.slot)
        gpu.draw(drops)
    }

    /** Программа с [CryShaders.FACE] и то, что в ней одно на все лица. */
    private fun ArtProgram.use(t: Double) {
        gpu.use(this)
        setSize()
        set("time", t.toFloat())
        set("near", scene.near.slot)
        set("lightT", rowsMap.texture)
        set("noiseT", noise)
    }

    private fun ArtProgram.setFace(f: CryFace) {
        val u = f.uniforms
        scene.fillOthers(f, others)
        set("slot", f.slot)
        set("fade", f.shown.toFloat())
        set4("other", others)
        set4("fO", u.origin)
        set4("fA", u.axis)
        set4("fL", u.lips)
        set4("mT", u.mouth)
        set4("mU", u.chin)
        set4("hd", u.head)
        set2("ro", u.roll)
        set4("bR", u.browRight)
        set4("bL", u.browLeft)
        set4("bA", u.brows)
        set4("nS", u.nose)
        set4("gz", u.look)
        set4("cry", u.cry)
        set4("eC", u.place)
        set4("eS", u.real)
        set4("eD", u.drawn)
        set4("eB", u.extra)
    }
}
