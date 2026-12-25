package n7.bondcast.faces

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/**
 * Расчёт жвачки: слежение за лицами, пузырь, клочья и числа для видеочипа. Видеочипа не касается, поэтому один на обе платформы.
 * Перенесён из lab/faces/shader/gum.js и сверен с ним тестом; менять вид — сначала там.
 *
 * Память просит один раз, на кадрах — ничего.
 */
internal class GumScene(isLight: Boolean) {

    val faces = Array(FACES) { GumFace(it) }
    val web = GumWeb()
    val skin = GumSkin()
    val ropes = GumRopes()
    val shreds = GumShreds(if (isLight) 34 else 54, FACES)
    val uniforms = GumUniforms()

    /** Номер показа: от него зависят пятно на лице, дыры и клочья, поэтому показы разные. До первого лица — [NONE]. */
    var show = NONE
        private set

    /** На сколько сменить свет на лицах в этом кадре: 1 — сразу. */
    var lightShare = 1.0
        private set

    private val slots = FaceSlots(faces)
    private val warp = GumWarp()
    private var width = 1
    private var height = 1
    private var isLit = false

    /** Лица начнутся заново: их места и скорости — в пикселях старого кадра. Пятно на лице остаётся прежним. */
    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
        warp.resize(width, height)
        shreds.resize(width, height)
        forget()
    }

    fun restart() {
        show = NONE
        forget()
    }

    private fun forget() {
        faces.forEach { it.forget() }
        shreds.stream.count = 0
        isLit = false
    }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        val frame = clamp(dt, .001, .1)
        slots.track(seen, t, max(dt, .001))
        if (show == NONE && seen.isNotEmpty()) show = pick(seen[0].mesh)
        for (f in faces) {
            if (!f.isUsed) continue
            if (f.lost == 0.0) f.swing(t, frame)
            f.place(t, warp)
        }
        shreds.build(faces, t, show)
        uniforms.fill(faces, t, width, height)
        lightShare = if (isLit) 1 - exp(-frame * 4) else 1.0
        isLit = faces.any { it.isUsed }
    }

    /** Случайное число показа — из того, где стоит первое лицо: так его повторит и образец. */
    private fun pick(mesh: FloatArray): Int = floor(hash(grain(mesh[FaceMesh.LIP_TOP * 3]), grain(mesh[FaceMesh.LIP_TOP * 3 + 1])) * 65536).toInt()

    private fun grain(x: Float): Int = floor(x * 64.0 + .5).toInt()

    companion object {
        const val FACES = 4
        const val NONE = -1
    }
}
