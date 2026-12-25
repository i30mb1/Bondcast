package n7.bondcast.faces

/**
 * Проходы, общие для видов с нарисованными глазами: маленькая камера → свет по лицам → цвет радужек → комната для отражений → просвет рта.
 * Дальше — кадр и лица, это у каждого вида своё: [setPictures] один раз на программу и [setFace] на каждое лицо.
 *
 * @param rowLength сколько точек света на лицо, если вид добавляет к четырём свои
 */
internal abstract class EyedArt<F : EyedFace>(
    gpu: ArtGpu, programs: EyedPrograms, protected val scene: EyedScene<F>, isLight: Boolean, private val rowLength: Int = 4,
) : SceneArt(gpu, programs) {

    protected val copy = built(programs.copy)
    private val room = built(programs.room)
    private val rows = built(programs.rows)
    private val iris = built(programs.iris)
    private val mirror = built(programs.mirror)
    private val mouth = built(programs.mouth)
    private val mirrorSide = if (isLight) 64 else 128

    // на весь показ
    protected lateinit var rowsMap: ArtTarget
        private set
    private lateinit var irisMap: ArtTarget
    protected lateinit var mirrorMap: ArtTarget
        private set
    private lateinit var lips: ArtVertices

    // зависят от размера кадра
    protected lateinit var roomMap: ArtTarget
        private set
    private lateinit var mouthMap: ArtTarget

    final override suspend fun SequenceScope<Unit>.prepareSteady() {
        rowsMap = gpu.target("rows", rowLength, EyedScene.FACES, ArtFormat.HALF)
        irisMap = gpu.target("iris", EyedScene.FACES * 2, 1, ArtFormat.HALF)
        mirrorMap = gpu.target("mirror", mirrorSide, mirrorSide, ArtFormat.HALF, isMipmapped = true)
        lips = gpu.triangles(scene.mouth.stream)
        prepareMore()
    }

    final override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val size = RoomSize(width, height)
        roomMap = sizedTarget("room", size.width, size.height, ArtFormat.BYTES, isMipmapped = true)
        mouthMap = sizedTarget("mouth", half(width), half(height), ArtFormat.BYTES)
        prepareMoreSized()
    }

    private fun half(it: Int) = maxOf(1, (it + 1) / 2)

    /** То же, что [prepareSteady] и [prepareSized], но для своего у вида. */
    protected open suspend fun SequenceScope<Unit>.prepareMore() = Unit

    protected open suspend fun SequenceScope<Unit>.prepareMoreSized() = Unit

    override fun restart() {
        super.restart()
        scene.restart()
    }

    final override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    final override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        if (scene.count > 0) drawBefore(frame.picture, t)
        gpu.drawCamera(copy, frame)
        if (scene.count > 0) paintFaces(frame, t)
    }

    /** Лица поверх камеры, в том же проходе; их [EyedScene.count] в [EyedScene.order]. */
    protected abstract fun paintFaces(frame: ArtFrame, t: Double)

    /** Насколько уплыла комната в отражениях. */
    protected abstract fun drift(t: Double): Double

    /** Свои числа в свет по лицам. */
    protected open fun ArtProgram.setRows() = Unit

    private fun drawBefore(camera: ArtTexture, t: Double) {
        gpu.drawRoom(room, camera, roomMap)
        gpu.drawLightRows(rows, roomMap, rowsMap, scene.light) { setRows() }
        if (scene.needsIris) {
            gpu.open(irisMap, ArtStart.Keep)
            gpu.use(iris)
            iris.set("cam", camera)
            iris.setSize()
            iris.set4("at", scene.irisAt)
            gpu.drawFull()
        }
        // отражение одно на всех — у самого близкого
        val near = scene.order[scene.count - 1]
        gpu.open(mirrorMap, ArtStart.Overwrite)
        gpu.use(mirror)
        mirror.set("env", roomMap.texture)
        mirror.set("lightT", rowsMap.texture)
        mirror.set("slot", near.slot)
        mirror.set("drift", drift(t).toFloat())
        mirror.set("at", near.middle(FaceMesh.EAR_LEFT, FaceMesh.EAR_RIGHT, 0) / width, 1 - near.middle(FaceMesh.FOREHEAD, FaceMesh.CHIN_TIP, 1) / height)
        gpu.drawFull()
        gpu.buildMipmaps(mirrorMap)
        gpu.drawMouth(mouth, lips, scene.mouth, mouthMap, width, height)
    }

    private fun F.middle(a: Int, b: Int, axis: Int): Float = ((landmarks[a * 3 + axis] + landmarks[b * 3 + axis]) / 2).toFloat()

    /** Картинки для [LiveShaders] и [EyeShaders]; одни на все лица. */
    protected fun ArtProgram.setPictures(camera: ArtTexture) {
        set("cam", camera)
        set("env", roomMap.texture)
        set("mask", mouthMap.texture)
        set("room", mirrorMap.texture)
        set("irisT", irisMap.texture)
        set("noiseT", noise)
        set("lightT", rowsMap.texture)
        setSize()
    }

    /** Числа одного лица для них же. */
    protected fun ArtProgram.setFace(f: F) {
        scene.fill(f)
        val u = scene.uniforms
        set("slot", f.slot)
        set4("cheek", u.cheek)
        set4("other", u.others)
        set4("mO", u.mouth)
        set4("mA", u.axis)
        set4("mJ", u.jaw)
        set4("mK", u.wide)
        set4("eC", u.place)
        set4("eS", u.real)
        set4("eD", u.drawn)
        set4("eL", u.lids)
        set4("eG", u.look)
        set4("eP", u.iris)
        set4("eM", u.shake)
    }
}
