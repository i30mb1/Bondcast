package n7.bondcast.faces

/**
 * Чёрная дыра на обед: [HoleScene] считает, где она и что с лицом, здесь её рисует видеочип.
 *
 * Порядок проходов: голова → раскрытый рот → маленькая камера и она же без головы → свет дыры на голове → сама дыра → кадр, поверх искры.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class HoleArt(private val isLight: Boolean, gpu: ArtGpu, programs: HolePrograms = HolePrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (HoleTimeline.LENGTH_S * 1e9).toLong()

    private val scene = HoleScene(isLight)
    private val sizes get() = scene.sizes
    private val headPoints = HoleHead()

    private val copy = built(programs.copy)
    private val head = built(programs.head)
    private val mouth = built(programs.mouth)
    private val street = built(programs.street)
    private val lamp = built(programs.lamp)
    private val hole = built(programs.hole)
    private val picture = built(programs.picture)
    private val spark = built(programs.spark)

    // на весь показ
    private lateinit var rays: ArtTexture
    private lateinit var holeMap: ArtTarget
    private lateinit var headMesh: ArtVertices
    private lateinit var mouthMesh: ArtVertices
    private lateinit var sparks: ArtVertices

    // зависят от размера кадра
    private lateinit var headMap: ArtTarget
    private lateinit var lampMap: ArtTarget
    private lateinit var mouthMap: ArtTarget

    /** Две картинки: камера и она же без голов. */
    private lateinit var streetMap: ArtTarget

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        val paths = HoleRays()
        while (!paths.fill(RAYS)) yield(Unit)
        yield(Unit)
        rays = gpu.table("rays", HoleRays.WIDTH, HoleRays.HEIGHT, paths.data)
        yield(Unit)
        val side = if (isLight) 384 else 640
        holeMap = gpu.target("hole", side, side, ArtFormat.HALF, isMipmapped = true)
        headMesh = gpu.triangles(headPoints.vertices, gpu.numbers(HoleHead.TRIANGLES))
        mouthMesh = gpu.triangles(scene.mouth)
        sparks = gpu.strips(scene.sparks.stream)
    }

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val s = sizes
        headMap = sizedTarget("head", s.headWidth, s.headHeight, ArtFormat.HALF, hasDepth = true)
        lampMap = sizedTarget("lamp", s.headWidth, s.headHeight, ArtFormat.HALF)
        yield(Unit)
        mouthMap = sizedTarget("mouth", s.mouthWidth, s.mouthHeight, ArtFormat.BYTES)
        streetMap = sizedTarget("street", s.room.width, s.room.height, ArtFormat.BYTES, ArtFormat.BYTES, isMipmapped = true)
    }

    // ---------- кадр

    override fun restart() {
        super.restart()
        scene.restart()
    }

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        val main = scene.main
        if (main == null || scene.amount <= 0 || t >= HoleTimeline.LENGTH_S) return gpu.drawCamera(copy, frame)
        drawHead()
        drawMouth()
        drawStreet(frame.picture)
        drawLamp(main.size)
        if (scene.isOut) drawHole(t)
        drawPicture(frame)
        drawSparks()
    }

    private fun drawHead() {
        gpu.open(headMap, nothing)
        gpu.use(head)
        head.setSize()
        for (f in scene.faces) {
            if (!f.isUsed || f.shown <= 0) continue
            headPoints.fill(f)
            head.set("depth", (1 / f.size).toFloat())
            gpu.draw(headMesh)
        }
    }

    private fun drawMouth() {
        gpu.open(mouthMap, nothing)
        if (scene.mouth.count == 0) return
        gpu.use(mouth)
        mouth.setSize()
        gpu.draw(mouthMesh)
    }

    private fun drawStreet(camera: ArtTexture) {
        gpu.open(streetMap, ArtStart.Overwrite)
        gpu.use(street)
        street.set("cam", camera)
        street.set("geo", headMap.texture)
        street.set("px", 1f / sizes.room.width, 1f / sizes.room.height)
        gpu.drawFull()
        gpu.buildMipmaps(streetMap)
    }

    private fun drawLamp(size: Double) {
        gpu.open(lampMap, ArtStart.Overwrite)
        gpu.use(lamp)
        lamp.set("geo", headMap.texture)
        lamp.setSize()
        lamp.set("S", size.toFloat())
        lamp.set("dark", scene.shade.toFloat())
        lamp.set3("lamp", scene.uniforms.lamp)
        gpu.drawFull()
    }

    private fun drawHole(t: Double) {
        gpu.open(holeMap, ArtStart.Overwrite)
        gpu.use(hole)
        hole.set("rays", rays)
        hole.set("noiseT", noise)
        hole.set("time", t.toFloat())
        hole.set("fire", scene.fire.toFloat())
        hole.set("bmax", HoleRays.FARTHEST.toFloat())
        hole.set4("pose", scene.uniforms.pose)
        gpu.drawFull()
        gpu.buildMipmaps(holeMap)
    }

    private fun drawPicture(frame: ArtFrame) {
        val u = scene.uniforms
        gpu.open(frame.output, ArtStart.Overwrite)
        gpu.use(picture)
        picture.set("cam", frame.picture)
        picture.set("env", streetMap.texture)
        picture.set("plate", streetMap.second)
        picture.set("geo", headMap.texture)
        picture.set("light", lampMap.texture)
        picture.set("mask", mouthMap.texture)
        picture.set("hole", holeMap.texture)
        picture.set("noiseT", noise)
        picture.setSize()
        picture.set4("mO", u.mouth)
        picture.set4("mA", u.axis)
        picture.set4("mJ", u.jaw)
        picture.set4("mK", u.wide)
        picture.set4("bl", u.cheeks)
        picture.set4("puff", u.puff)
        picture.set4("eye", u.eyes)
        picture.set4("hC", u.hole)
        picture.set4("hS", u.pull)
        picture.set4("tA", u.tube)
        picture.set4("tB", u.along)
        picture.set4("wave", u.wave)
        picture.set4("lip", u.lips)
        picture.set4("ball", u.ball)
        picture.set2("O2", u.head)
        picture.set4("look", u.look)
        picture.set("amount", scene.amount.toFloat())
        gpu.drawFull()
    }

    private fun drawSparks() {
        if (scene.sparks.stream.count == 0) return
        gpu.use(spark)
        spark.setSize()
        gpu.draw(sparks)
    }

    private companion object {
        /** Строк таблицы лучей за кадр: на телефоне около миллисекунды. */
        const val RAYS = 24
    }
}
