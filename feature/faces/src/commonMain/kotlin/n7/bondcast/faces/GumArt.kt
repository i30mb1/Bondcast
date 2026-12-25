package n7.bondcast.faces

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Жвачка: надул пузырь, он лопнул и залепил лицо, рот всё втянул обратно. Расчёт — в [GumScene], здесь его рисует видеочип.
 *
 * Порядок проходов: маленькая камера → свет на лицах → рельеф прилипшей жвачки, один на показ → кадр: камера, поверх лицо с надутыми
 * щеками, поверх плёнка между губ, жвачка на лице, нитки, пузырь и клочья.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class GumArt(isLight: Boolean, gpu: ArtGpu, programs: GumPrograms = GumPrograms(isLight)) : SceneArt(gpu, programs) {

    override val lengthNs: Long = (GumTimeline.LENGTH_S * 1e9).toLong()

    private val scene = GumScene(isLight)

    private val copy = built(programs.copy)
    private val room = built(programs.room)
    private val light = built(programs.light)
    private val relief = built(programs.relief)
    private val picture = built(programs.picture)
    private val web = built(programs.web)
    private val skin = built(programs.skin)
    private val rope = built(programs.rope)
    private val ball = built(programs.ball)
    private val tear = built(programs.tear)
    private val shred = built(programs.shred)

    // на весь показ
    private lateinit var lightMap: ArtTarget
    private lateinit var reliefMap: ArtTarget
    private lateinit var skinMesh: ArtVertices
    private lateinit var webMesh: ArtVertices
    private lateinit var ropes: ArtVertices
    private lateinit var shreds: ArtVertices
    private lateinit var ballMesh: ArtVertices
    private val side = if (isLight) 512 else 1024
    private val rings = if (isLight) 30 else 44
    private val sectors = if (isLight) 48 else 72

    /** Сколько строк рельефа для этого показа уже готово. */
    private var baked = 0

    // зависят от размера кадра
    private lateinit var roomMap: ArtTarget

    private val cut = IntArray(4)

    // ---------- подготовка

    override suspend fun SequenceScope<Unit>.prepareSteady() {
        lightMap = gpu.target("light", GumScene.FACES, 1, ArtFormat.HALF)
        reliefMap = gpu.target("relief", side, side, ArtFormat.HALF, isMipmapped = true)
        yield(Unit)
        skinMesh = gpu.triangles(scene.skin.stream, gpu.numbers(FaceMesh.oriented))
        webMesh = gpu.triangles(scene.web.stream, gpu.numbers(GumMesh.grid(GumWeb.COLUMNS, GumWeb.ROWS)))
        ropes = gpu.triangles(scene.ropes.stream, gpu.numbers(GumMesh.ribbons(GumRopes.COUNT, GumRopes.STEPS)))
        shreds = gpu.strips(scene.shreds.stream)
        ballMesh = gpu.triangles(GumBall.stream(rings, sectors), gpu.numbers(GumMesh.grid(sectors, rings)))
        GumMesh.canon
    }

    override suspend fun SequenceScope<Unit>.prepareSized() {
        scene.resize(width, height)
        val size = RoomSize(width, height)
        roomMap = sizedTarget("room", size.width, size.height, ArtFormat.BYTES, isMipmapped = true)
    }

    // ---------- кадр

    override fun restart() {
        super.restart()
        scene.restart()
        baked = 0
    }

    override fun advance(faces: List<ArtFace>, t: Double, dt: Double) = scene.advance(faces, t, dt)

    override fun paint(frame: ArtFrame, t: Double, dt: Double) {
        if (t >= GumTimeline.LENGTH_S) return gpu.drawCamera(copy, frame)
        val camera = frame.picture
        gpu.drawRoom(room, camera, roomMap)
        gpu.drawLight(light, roomMap, lightMap, scene.uniforms.cheeks, scene.lightShare.toFloat())
        bakeRelief(t)
        gpu.drawCamera(copy, frame)
        if (scene.uniforms.count > 0) drawFace(frame)
        for (f in scene.faces) if (f.isSeen) {
            if (GumTimeline.isPlastered(t)) {
                drawWeb(camera, f, t)
                drawSkin(camera, f, t)
                drawRopes(camera, f, t)
            }
            if (GumTimeline.isBall(t)) drawBall(camera, f, t) else if (GumTimeline.isTorn(t)) drawTear(camera, f, t)
        }
        if (scene.shreds.stream.count > 0) {
            shred.use(camera)
            gpu.draw(shreds)
        }
    }

    /** По полосе за кадр: пузырь ещё надувается, спешить некуда. Лицо пришло поздно — всё сразу. */
    private fun bakeRelief(t: Double) {
        if (scene.show == GumScene.NONE || baked == side) return
        val rows = if (t > HURRY_S) side - baked else side / BAKE_PARTS
        gpu.open(reliefMap, if (baked == 0) nothing else ArtStart.Keep)
        gpu.use(relief)
        relief.set("noiseT", noise)
        relief.set("seed", random(40).toFloat(), random(41).toFloat(), floor(random(42) * 90).toFloat(), floor(random(43) * 90).toFloat())
        relief.set("form", (.245 + .030 * random(44)).toFloat(), ((random(45) - .5) * .30).toFloat())
        cut[0] = 0
        cut[1] = baked
        cut[2] = side
        cut[3] = rows
        gpu.drawFull(cut)
        baked += rows
        if (baked == side) gpu.buildMipmaps(reliefMap)
    }

    /** Своё для каждого показа. */
    private fun random(what: Int): Double = hash(scene.show, what)

    /** Программа и то, что нужно всем, кто рисует на кадре. */
    private fun ArtProgram.use(camera: ArtTexture) {
        gpu.use(this)
        set("cam", camera)
        set("env", roomMap.texture)
        set("noiseT", noise)
        set("lightT", lightMap.texture)
        setSize()
        val short = min(width, height).toFloat()
        set("envK", short / width, short / height)
    }

    private fun ArtProgram.setWarp() {
        val u = scene.uniforms
        set("faces", u.count)
        set4("fO", u.origin)
        set4("fA", u.axis)
        set4("fJ", u.jaw)
        set4("fK", u.bend)
    }

    private fun drawFace(frame: ArtFrame) {
        picture.use(frame.picture)
        picture.setWarp()
        picture.set4("ball", scene.uniforms.ball)
        picture.set4("oval", scene.uniforms.oval)
        picture.set("slot", scene.uniforms.slots)
        drawInside(scene.uniforms.cut, frame.output)
    }

    // ---------- на лице

    private fun drawWeb(camera: ArtTexture, f: GumFace, t: Double) {
        scene.web.fill(f)
        web.use(camera)
        web.set("slot", f.slot)
        web.set("S", f.size.toFloat())
        web.set("seed", ((if (GumTimeline.isWebNew(t)) .37 else .12) + f.slot * .21 + random(5)).toFloat())
        web.set("wear", GumTimeline.webWear(t).toFloat())
        web.set("born", GumTimeline.webBorn(t).toFloat())
        web.set("on", (GumTimeline.webShown(t) * f.shown).toFloat())
        gpu.draw(webMesh)
    }

    private fun drawSkin(camera: ArtTexture, f: GumFace, t: Double) {
        scene.skin.fill(f)
        skin.use(camera)
        skin.set("gumT", reliefMap.texture)
        val cheeks = scene.uniforms.cheeks
        val o = f.slot * 4
        skin.set("cheek", cheeks[o], cheeks[o + 1], cheeks[o + 2], cheeks[o + 3])
        skin.set("slot", f.slot)
        skin.set("S", f.size.toFloat())
        skin.set("show", GumTimeline.reveal(t).toFloat())
        skin.set("sl", GumTimeline.slurp(t).toFloat())
        skin.set("seen", f.shown.toFloat())
        skin.set("time", t.toFloat())
        skin.set("flip", f.side.toFloat())
        gpu.draw(skinMesh)
    }

    private fun drawRopes(camera: ArtTexture, f: GumFace, t: Double) {
        scene.ropes.fill(f, t, scene.show)
        rope.use(camera)
        rope.set("gumT", reliefMap.texture)
        rope.set("slot", f.slot)
        rope.set("S", f.size.toFloat())
        rope.set("seen", f.shown.toFloat())
        rope.set("flip", f.side.toFloat())
        gpu.draw(ropes)
    }

    // ---------- пузырь

    private fun drawBall(camera: ArtTexture, f: GumFace, t: Double) {
        ball.use(camera)
        ball.setWarp()
        ball.setShape(f, t)
        val b = f.ball
        ball.set("thin", smooth(.08, .80, b.full).toFloat())
        ball.set("on", (GumTimeline.ballShown(t) * f.shown).toFloat())
        ball.set("free", if (GumTimeline.isLump(t)) 0f else (.5 * smooth(.05, .22, b.full)).toFloat())
        ball.set("spot", f.x.toFloat(), f.y.toFloat(), f.axisX.toFloat(), f.axisY.toFloat())
        ball.set(
            "mouth", f.lipDown(FaceMesh.LIP_TOP).toFloat(), f.lipDown(FaceMesh.LIP_BOTTOM).toFloat(),
            -f.lipAcross(FaceMesh.MOUTH_LEFT).toFloat(), f.lipAcross(FaceMesh.MOUTH_RIGHT).toFloat(),
        )
        ball.set("corner", ((f.lipDown(FaceMesh.MOUTH_LEFT) + f.lipDown(FaceMesh.MOUTH_RIGHT)) / 2).toFloat())
        ball.set("C", b.x.toFloat(), b.y.toFloat())
        gpu.draw(ballMesh)
    }

    private fun drawTear(camera: ArtTexture, f: GumFace, t: Double) {
        tear.use(camera)
        tear.setShape(f, t)
        val burst = clamp((t - GumTimeline.POP) / GumTimeline.TEAR_S, 0.0, 1.0)
        // где на пузыре первая дыра
        val angle = random(11 + f.slot) * PI * 2
        val away = .25 + .45 * random(21 + f.slot)
        tear.set("burst", burst.toFloat())
        tear.set("hole0", (cos(angle) * away).toFloat(), (sin(angle) * away).toFloat(), sqrt(1 - away * away).toFloat())
        tear.set("on", ((1 - smooth(.88, 1.0, burst)) * f.shown).toFloat())
        gpu.draw(ballMesh)
    }

    /** Числа для [GumBallShaders.SHAPE]. */
    private fun ArtProgram.setShape(f: GumFace, t: Double) {
        val b = f.ball
        set("slot", f.slot)
        set("M", b.x.toFloat(), b.y.toFloat(), 0f)
        setAxis("axisX", b.axisX)
        setAxis("axisY", b.axisY)
        setAxis("axisZ", b.axisZ)
        set("shape", b.radius.toFloat(), b.ring.toFloat(), b.sag.toFloat(), b.neck.toFloat())
        set("lag", b.lagX.toFloat(), b.lagY.toFloat(), 0f, 0f)
        val x = f.jelly[0].toFloat()
        val y = f.jelly[1].toFloat()
        set("jelly", x, y, x * .7f, y * .5f)
        set("S", f.size.toFloat())
        set("time", GumTimeline.ballTime(t).toFloat())
        set("tremble", GumTimeline.tremble(t).toFloat())
        set("lump", ((if (GumTimeline.isLump(t)) 1.5 else 1.0) * (1 - smooth(.09, .24, b.full))).toFloat())
    }

    private fun ArtProgram.setAxis(name: String, axis: DoubleArray) = set(name, axis[0].toFloat(), axis[1].toFloat(), axis[2].toFloat())

    private companion object {
        const val BAKE_PARTS = 8

        /** Дальше рельеф по частям к хлопку не успеет. */
        const val HURRY_S = 2.0
    }
}
