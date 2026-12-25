package n7.bondcast.faces

/** Одно лицо под золотом: поверхность, что рисуем, застывшее выражение и свои капли. Глубина здесь — к зрителю, наоборот против [landmarks]. */
internal class MidasFace(slot: Int) : SlotFace(slot) {

    /** Середина лица: между лбом и подбородком. */
    val centre = DoubleArray(3)

    /** Точки [MidasMesh], в пикселях кадра. */
    val points = Floats(MidasMesh.POINTS * 3)

    /** Сглаженная скорость головы, пикселей в секунду. */
    var driftX = 0.0
        private set
    var driftY = 0.0
        private set

    /** Выражение запомнено, маска твёрдая. */
    var isCaught = false
        private set

    /** Яркость лица уже снята; ставит тот, кто рисует. */
    var isCaptured = false

    /** Где был низ, когда потёки застыли, в осях лица. */
    var solidAcross = 0.0
        private set
    var solidDown = 1.0
        private set

    val drops = MidasDrops()

    /** Сила струи сверху. */
    var stream = 0.0

    /** Сколько капель уже сорвалось с каждого потёка. */
    val fallen = IntArray(MidasDrips.COUNT)
    var isNoseGone = false

    private val caught = Floats(FaceMesh.POINTS * 3)
    private val fit = MidasFit()

    override fun forget() {
        super.forget()
        driftX = 0.0
        driftY = 0.0
        isCaught = false
        isCaptured = false
        isNoseGone = false
        fallen.fill(0)
        drops.clear()
    }

    override fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        val isSame = isUsed && lost == 0.0
        val fromX = centre[0]
        val fromY = centre[1]
        super.update(id, mesh, dt, isSudden)
        for (k in 0..2) centre[k] = (landmarks[FaceMesh.CHIN_TIP * 3 + k] + landmarks[FaceMesh.FOREHEAD * 3 + k]) / 2
        centre[2] = -centre[2]
        val step = clamp(dt, .001, .1)
        driftX = if (isSame) mix(driftX, (centre[0] - fromX) / step, .6) else 0.0
        driftY = if (isSame) mix(driftY, (centre[1] - fromY) / step, .6) else 0.0
    }

    /** Лица в кадре нет — и рывка головы нет. */
    fun rest() {
        if (lost == 0.0) return
        driftX = 0.0
        driftY = 0.0
    }

    /** Поверхность этого кадра. */
    fun pose(t: Double) {
        for (i in 0 until FaceMesh.POINTS * 3) points[i] = if (i % 3 == 2) -landmarks[i] else landmarks[i]
        if (!isCaught && t >= MidasTimeline.CAPTURE) catch()
        val held = if (isCaught) 1 - MidasTimeline.release(t) else 0.0
        if (held > 0) harden(t, held)
        close(0, .018)
        close(1, .018)
        val top = FaceMesh.LIP_TOP * 3
        val bottom = FaceMesh.LIP_BOTTOM * 3
        val open = length(points[top] - points[bottom], points[top + 1] - points[bottom + 1]) / size
        close(2, .004 - open * 1.1)
        dress()
    }

    /** Золото в это время закрывает всё лицо, и подмены не видно. */
    private fun catch() {
        points.raw.copyInto(caught.raw, 0, 0, caught.size)
        isCaught = true
        solidAcross = axisAcross[1]
        solidDown = axisAcross[0]
    }

    private fun harden(t: Double, held: Double) {
        fit.measure(caught, points)
        val hit = MidasTimeline.shake(t) * .011 * size
        fit.push(axisAcross[0] * hit, axisAcross[1] * hit)
        for (i in 0 until FaceMesh.POINTS) {
            val share = held * MidasMesh.hold[i]
            for (k in 0..2) points[i * 3 + k] = mix(points[i * 3 + k], fit.place(caught, i, k), share)
        }
    }

    /** Точка в середине отверстия: веко выпуклое, рот вогнут. */
    private fun close(hole: Int, up: Double) {
        val ring = MidasMesh.HOLES[hole]
        val o = (FaceMesh.POINTS + hole) * 3
        for (k in 0..2) {
            var sum = 0.0
            for (i in ring) sum += points[i * 3 + k]
            points[o + k] = sum / ring.size + toViewer(k) * up * size
        }
    }

    /** Юбка: сверху — на темя, снизу — под челюсть. */
    private fun dress() {
        val oval = FaceMesh.OVAL
        for (n in oval.indices) {
            val i = oval[n] * 3
            var a = 0.0
            var b = 0.0
            for (k in 0..2) {
                val d = points[i + k] - centre[k]
                a += d * toRight(k)
                b += d * toChin(k)
            }
            val l = length(a, b).orOne()
            a /= l
            b /= l
            val top = smooth(-.55, -.97, b)
            val low = smooth(.3, .95, b)
            for (row in MidasMesh.SKIRT.indices) {
                val e = MidasMesh.SKIRT[row] * size
                val out = e * mix(mix(.42, .80, top), .34, low) * (if (row > 0) .86 else 1.0)
                val back = e * mix(mix(.90, .50, top), .85, low) * (if (row > 0) 1.15 else .8)
                val o = (MidasMesh.SKIRT_FROM + row * oval.size + n) * 3
                for (k in 0..2) points[o + k] = points[i + k] + (toRight(k) * a + toChin(k) * b) * out - toViewer(k) * back
            }
        }
    }

    // оси лица: вправо, к подбородку и к зрителю
    private fun toRight(axis: Int) = if (axis == 2) -axisAcross[2] else axisAcross[axis]

    private fun toChin(axis: Int) = if (axis == 2) -axisDown[2] else axisDown[axis]

    private fun toViewer(axis: Int) = when (axis) {
        0 -> normalX
        1 -> normalY
        else -> -normalZ
    }
}
