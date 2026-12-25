package n7.bondcast.faces

import kotlin.math.max
import kotlin.math.roundToInt

/** Размеры промежуточных картинок. */
internal class MidasSizes(val width: Int, val height: Int, val isLight: Boolean) {

    /** Золото на экране: нормали. */
    val metalWidth = part(width, if (isLight) 3.0 else 2.0)
    val metalHeight = part(height, if (isLight) 3.0 else 2.0)

    /** Свет золота вокруг: близкий и дальний. */
    val glowWidth = part(width, GLOW)
    val glowHeight = part(height, GLOW)
    val farWidth = part(glowWidth, 2.0)
    val farHeight = part(glowHeight, 2.0)

    val room = RoomSize(width, height)

    /** Плитки лица: толщина золота и рельеф. */
    val film = if (isLight) 192 else 256
    val relief = if (isLight) 256 else 384

    /** Комната, которая отражается. */
    val mirror = if (isLight) 128 else 256

    private fun part(it: Int, of: Double) = max(1, (it / of).roundToInt())

    companion object {
        /** Плитка объёма лица. */
        const val SHAPE = 128
        private const val GLOW = 8.0
    }
}

/**
 * Расчёт золотой маски: лица, поверхность, потёки, капли и числа для видеочипа. Самого видеочипа не касается, поэтому один на обе платформы.
 * Перенесён из lab/faces/shader/midas.js и сверен с ним тестом; менять вид — сначала там.
 *
 * Память просит один раз, на кадрах — ничего.
 */
internal class MidasScene(private val isLight: Boolean) {

    val faces = Array(FACES) { MidasFace(it) }
    val drips = MidasDrips()
    val uniforms = MidasUniforms()

    /** Вершины золота: место в плитке, место от середины лица, место на картинке. */
    val surface = VertexStream(MidasMesh.POINTS, 2, 3, 2)

    var sizes = MidasSizes(1, 1, isLight)
        private set

    private val slots = FaceSlots(faces)

    /** Прежнее забудется: капли посчитаны в пикселях старого кадра. */
    fun resize(width: Int, height: Int) {
        sizes = MidasSizes(width, height, isLight)
        restart()
    }

    fun restart() = faces.forEach { it.forget() }

    /** @param t секунды от начала показа. @param dt с прошлого кадра. */
    fun advance(seen: List<ArtFace>, t: Double, dt: Double) {
        slots.track(seen, t, max(dt, .001))
        drips.clear()
        for (f in faces) {
            if (!f.isUsed) continue
            f.rest()
            f.pose(t)
            drips.build(f, t, sizes.height.toDouble())
        }
        uniforms.fill(faces, t, sizes)
    }

    /** Поверхность одного лица — в [surface]. */
    fun fillSurface(f: MidasFace) {
        surface.count = 0
        val d = surface.data
        for (i in 0 until MidasMesh.POINTS) {
            val o = surface.next()
            d[o] = MidasMesh.places[i * 2]
            d[o + 1] = MidasMesh.places[i * 2 + 1]
            for (k in 0..2) d[o + 2 + k] = (f.points[i * 3 + k] - f.centre[k]) / f.size
            d[o + 5] = f.points[i * 3] / sizes.width
            d[o + 6] = 1 - f.points[i * 3 + 1] / sizes.height
        }
    }

    companion object {
        const val FACES = 4
    }
}
