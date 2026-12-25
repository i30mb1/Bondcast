package n7.bondcast.faces

/**
 * Расчёт безумных глаз; рисует их [CrazyArt]. Перенесён из lab/faces/shader/crazy.js и сверен с ним тестом; менять вид — сначала там.
 */
internal class CrazyScene : EyedScene<CrazyFace>(Array(FACES) { CrazyFace(it) }) {

    /** Вырез вокруг лица: x, y, ширина, высота, y вверх. */
    val cut = IntArray(4)

    fun bound(f: CrazyFace) {
        val x = f.landmarks[FaceMesh.NOSE_BASE * 3]
        val y = f.landmarks[FaceMesh.NOSE_BASE * 3 + 1]
        cut.cover(x - 1.2 * f.size, y - 1.35 * f.size, x + 1.2 * f.size, y + 1.35 * f.size, width, height)
    }
}
