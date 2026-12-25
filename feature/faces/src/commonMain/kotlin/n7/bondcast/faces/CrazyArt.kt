package n7.bondcast.faces

/**
 * Безумные глаза: [CrazyScene] считает, что делают глаза, здесь их рисует видеочип — [EyedArt], потом одна программа на вырез вокруг
 * каждого лица. Ни сеток, ни глубины: глаз, веки и кожа вокруг считаются в точке.
 *
 * @param isLight вид попроще для слабых телефонов
 */
internal class CrazyArt(
    isLight: Boolean, gpu: ArtGpu, private val eyes: CrazyScene = CrazyScene(), programs: CrazyPrograms = CrazyPrograms(isLight),
) : EyedArt<CrazyFace>(gpu, programs, eyes, isLight) {

    override val lengthNs: Long = (CrazyTimeline.LENGTH_S * 1e9).toLong()

    private val face = built(programs.face)

    override fun drift(t: Double): Double = CrazyTimeline.drift(t)

    override fun paintFaces(frame: ArtFrame, t: Double) {
        gpu.use(face)
        face.setPictures(frame.picture)
        for (i in 0 until eyes.count) {
            val f = eyes.order[i]
            face.setFace(f)
            face.set("show", (CrazyTimeline.shown(t) * f.shown).toFloat())
            face.set(
                "head", f.landmarks[FaceMesh.NOSE_BASE * 3].toFloat(), f.landmarks[FaceMesh.NOSE_BASE * 3 + 1].toFloat(),
                (-f.stretch * .55).toFloat(), f.stretch.toFloat(),
            )
            eyes.bound(f)
            drawInside(eyes.cut, frame.output)
        }
    }
}
