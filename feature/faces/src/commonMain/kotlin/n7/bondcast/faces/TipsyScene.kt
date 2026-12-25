package n7.bondcast.faces

import kotlin.math.log2
import kotlin.math.max

/**
 * Расчёт хмельного лица; рисует его [TipsyArt]. Перенесён из lab/faces/shader/tipsy.js и сверен с ним тестом; менять вид — сначала там.
 */
internal class TipsyScene : EyedScene<TipsyFace>(Array(FACES) { TipsyFace(it) }) {

    /** Летящая пена всех лиц. */
    val flecks = VertexStream(FACES * TipsyFlecks.STRIPS, *TipsyFlecks.PARTS.toIntArray())

    /** Где мерить свет кожи вокруг глаз: место на маленькой камере и её уменьшенная копия. На лицо [TipsyUniforms.SPOTS], по местам лиц. */
    val spots = FloatArray(FACES * TipsyUniforms.SPOTS * 3)
    val own = TipsyUniforms()

    /** @param roomWidth ширина маленькой камеры */
    fun fillSpots(roomWidth: Int) {
        for (f in faces) if (f.isUsed) for (j in 0 until TipsyUniforms.SPOTS) {
            val from = TipsyUniforms.SKIN[j] * 3
            val o = (f.slot * TipsyUniforms.SPOTS + j) * 3
            spots[o] = (f.landmarks[from] / width).toFloat()
            spots[o + 1] = (1 - f.landmarks[from + 1] / height).toFloat()
            spots[o + 2] = log2(max(f.size * roomWidth / width * .055, 1.0)).toFloat()
        }
    }

    fun fillFlecks(t: Double) {
        flecks.count = 0
        for (f in faces) if (f.isSeen) f.flecks.fill(flecks, t, width, height)
    }

    /** Числа одного лица, которых нет в [uniforms], — в [own]. */
    fun fillOwn(f: TipsyFace, t: Double) = own.fill(f, t, width, height)

    companion object {
        /** Точек света на лицо: обычные четыре и кожа вокруг глаз. */
        const val ROW = 4 + TipsyUniforms.SPOTS
    }
}
