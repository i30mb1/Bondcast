package n7.bondcast.faces

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Куски кадра, где нужен полный шейдер: лицо вместе с жидкостью. Задевшие друг друга слиты. */
internal class VomitBoxes {

    private val boxes = Floats(VomitScene.FACES * 4)
    private var height = 0.0
    var count = 0
        private set

    fun build(faces: Array<VomitFace>, width: Int, height: Int) {
        this.height = height.toDouble()
        count = 0
        for (f in faces) if (f.isUsed) add(f, width.toDouble(), height.toDouble())
    }

    private fun add(f: VomitFace, width: Double, height: Double) {
        val b = boxes
        var x0 = f.box[0]
        var y0 = f.box[1]
        var x1 = f.box[2]
        var y1 = max(f.box[3], f.y + f.size * .46)
        for (i in FaceMesh.OVAL) {
            x0 = min(x0, f.moved[i * 2])
            y0 = min(y0, f.moved[i * 2 + 1])
            x1 = max(x1, f.moved[i * 2])
            y1 = max(y1, f.moved[i * 2 + 1])
        }
        val margin = f.size * .06
        x0 = clamp(x0 - margin, 0.0, width)
        y0 = clamp(y0 - margin, 0.0, height)
        x1 = clamp(x1 + margin, 0.0, width)
        y1 = clamp(y1 + margin, 0.0, height)
        if (x1 - x0 <= 1 || y1 - y0 <= 1) return
        var i = 0
        while (i < count) {
            val o = i * 4
            if (x0 >= b[o + 2] || b[o] >= x1 || y0 >= b[o + 3] || b[o + 1] >= y1) {
                i++
                continue
            }
            x0 = min(x0, b[o])
            y0 = min(y0, b[o + 1])
            x1 = max(x1, b[o + 2])
            y1 = max(y1, b[o + 3])
            count--
            b.raw.copyInto(b.raw, o, count * 4, count * 4 + 4)
            i = 0 // вырос — проверить всех заново
        }
        val o = count++ * 4
        b[o] = x0
        b[o + 1] = y0
        b[o + 2] = x1
        b[o + 3] = y1
    }

    /** Вырез для видеочипа: слева, снизу, ширина, высота. @param scale во сколько раз цель меньше кадра. */
    fun cut(i: Int, scale: Double, out: IntArray) {
        val left = floor(boxes[i * 4] * scale).toInt()
        val bottom = floor((height - boxes[i * 4 + 3]) * scale).toInt()
        out[0] = left
        out[1] = bottom
        out[2] = ceil(boxes[i * 4 + 2] * scale).toInt() - left
        out[3] = ceil((height - boxes[i * 4 + 1]) * scale).toInt() - bottom
    }
}
