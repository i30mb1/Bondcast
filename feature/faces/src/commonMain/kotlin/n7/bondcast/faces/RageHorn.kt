package n7.bondcast.faces

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Рога одного лица: где корни, куда смотрят и сколько им места. Каждый удар пара выталкивает их дальше, на рыке они накаляются, а когда
 * копоть осыпается — втягиваются. Образец — lab/faces/shader/rage.js.
 */
internal class RageHorns {

    /** Корни на лбу, в осях лица: x и y левого, потом правого. */
    val roots = FloatArray(4)

    /** Они же на экране. */
    val rootX = DoubleArray(2)
    val rootY = DoubleArray(2)

    /** Высота корня к зрителю, в высотах лица. */
    val rootZ = DoubleArray(2)

    /** Оси головы: вправо, вверх, к зрителю. */
    val axes = FloatArray(9)
    private val right = DoubleArray(3)
    private val up = DoubleArray(3)
    private val out = DoubleArray(3)

    /** У края кадра пара стоит теснее и короче, иначе её срезало бы. */
    var wide = 1.0
        private set
    var long = 1.0
        private set

    // место на роге после [find]
    var x = 0.0
        private set
    var y = 0.0
        private set
    var z = 0.0
        private set

    /** После гримасы: голова выросла и дрожит, корни вместе с ней. */
    fun place(f: RageFace, width: Int, height: Int) {
        turn(f)
        wide = 1.0
        long = 1.0
        for (n in 0..1) {
            val across = mix(f.across(FaceMesh.FOREHEAD), f.across(TEMPLES[n]), .80)
            val down = mix(f.down(FaceMesh.FOREHEAD), f.down(TEMPLES[n]), .80) - .020
            val x = f.movedX(across, down)
            val y = f.movedY(across, down)
            roots[n * 2] = across.toFloat()
            roots[n * 2 + 1] = down.toFloat()
            rootX[n] = x
            rootY[n] = y
            rootZ[n] = mix(f.height(FaceMesh.FOREHEAD), f.height(TEMPLES[n]), .8) / f.size
            val room = if (side(n) * right[0] > 0) width - x else x
            wide = min(wide, clamp(room / (f.size * LENGTH * .44 * max(abs(right[0]), .2)), .5, 1.0))
            long = min(long, clamp(y / (f.size * LENGTH * .90 * max(-up[1], .2)), .62, 1.0))
        }
    }

    private fun turn(f: RageFace) {
        between(f, FaceMesh.EAR_LEFT, FaceMesh.EAR_RIGHT, right)
        unit(right)
        between(f, FaceMesh.CHIN_TIP, FaceMesh.FOREHEAD, up)
        val along = up[0] * right[0] + up[1] * right[1] + up[2] * right[2]
        for (i in 0..2) up[i] -= along * right[i]
        unit(up)
        out[0] = right[1] * up[2] - right[2] * up[1]
        out[1] = right[2] * up[0] - right[0] * up[2]
        out[2] = right[0] * up[1] - right[1] * up[0]
        if (out[2] < 0) for (i in 0..2) out[i] = -out[i]
        for (i in 0..2) {
            axes[i] = right[i].toFloat()
            axes[3 + i] = up[i].toFloat()
            axes[6 + i] = out[i].toFloat()
        }
    }

    private fun between(f: RageFace, a: Int, b: Int, into: DoubleArray) {
        for (i in 0..2) into[i] = (f.landmarks[b * 3 + i] - f.landmarks[a * 3 + i]) * (if (i == 2) -1 else 1)
    }

    private fun unit(v: DoubleArray) {
        val l = length(v[0], v[1], v[2]).orOne()
        for (i in 0..2) v[i] /= l
    }

    /** Середина рога [n] на доле [share] от корня до острия, см. [x], [y], [z]. @param size [size]. */
    fun find(f: RageFace, n: Int, share: Double, size: Double) {
        val i = min((share * 4).toInt(), 3)
        val rest = share * 4 - i
        val k = LENGTH * long * size
        val a = mix(MIDDLE[i * 3], MIDDLE[i * 3 + 3], rest) * side(n) * wide * k
        val b = mix(MIDDLE[i * 3 + 1], MIDDLE[i * 3 + 4], rest) * k
        val c = mix(MIDDLE[i * 3 + 2], MIDDLE[i * 3 + 5], rest) * k
        val high = right[2] * a + up[2] * b + out[2] * c
        val near = 1 / max(1 - high / RageView.CAMERA, .4)
        x = rootX[n] + (right[0] * a + up[0] * b + out[0] * c) * f.size * near
        y = rootY[n] + (right[1] * a + up[1] * b + out[1] * c) * f.size * near
        z = (rootZ[n] + high) * f.size
    }

    companion object {
        /** Высот лица. */
        const val LENGTH = .68

        /** Точки сетки там, где лоб переходит в виски. */
        private val TEMPLES = intArrayOf(103, 332)

        /** Середина правого рога от корня до острия, в его длинах: x, y, z. */
        private val MIDDLE = doubleArrayOf(.006, .018, .014, .150, .162, .093, .296, .370, .087, .347, .615, .047, .281, .832, .097)

        /** −1 у левого в кадре. */
        fun side(n: Int): Double = if (n == 0) -1.0 else 1.0

        /** Насколько вылезли. */
        fun size(t: Double): Double {
            val grown = push(t, RageTimeline.JETS[0], .20, .30, 3.2) + push(t, RageTimeline.JETS[2], .20, .24, 3.4) +
                push(t, RageTimeline.JETS[4], .20, .24, 3.4) + push(t, RageTimeline.ROAR, .22, .22, 3.4)
            val away = RageTimeline.step(RageTimeline.FALL + .06, RageTimeline.CLEAN - .02, t)
            return grown * (1 + .10 * bump(away, 0.0, .22, .30, .5)) * (1 - clamp((away - .28) / .72, 0.0, 1.0).pow(2.2))
        }

        private fun push(t: Double, from: Double, long: Double, share: Double, spring: Double) =
            share * overshoot(RageTimeline.step(from, from + long, t), spring)

        /** Лоб вздут: рога вот-вот вылезут или только что ушли. */
        fun bulge(t: Double): Double =
            smooth(.42, 1.12, t) * (1 - smooth(RageTimeline.JETS[0], RageTimeline.JETS[0] + .12, t)) * (1 + .22 * sin(t * 34)) +
                .55 * bump(t, RageTimeline.CLEAN - .10, RageTimeline.CLEAN - .02, RageTimeline.CLEAN + .02, RageTimeline.CLEAN + .20)

        /** Складки кожи вокруг корней. */
        fun folds(t: Double): Double =
            smooth(RageTimeline.JETS[0], RageTimeline.JETS[0] + .1, t) * (1 - smooth(RageTimeline.CLEAN - .12, RageTimeline.CLEAN + .02, t))

        /** Докуда от корня поднялся накал. */
        fun front(t: Double): Double = mix(-.2, 1.3, smooth(RageTimeline.HOLD - .55, RageTimeline.ROAR + .10, t))

        /** Сила накала. @param fire [RageMood.fire]. */
        fun heat(t: Double, fire: Double): Double =
            bump(t, RageTimeline.HOLD - .5, RageTimeline.ROAR + .05, RageTimeline.SHUT - .05, RageTimeline.RING + .35) * (.86 + .14 * fire)
    }
}

/** Сетка рога, правого в кадре; файл пишет lab/faces/shader/horn.mjs, порядок байтов — там. У вершины место, нормаль, точка на картинке и доля длины. */
internal fun readHorn(file: ByteArray): ReadyMesh {
    val count = file.short(0)
    val triangles = ShortArray(file.short(2) * 3)
    val plain = ByteArray(count * 15 + triangles.size * 2)
    inflate(file, 8, file.short(4) or (file.short(6) shl 16), plain, plain.size)
    val rows = PackedRows(plain)
    val vertices = VertexStream(count, 3, 3, 3)
    val d = vertices.data
    repeat(count) { vertices.next() }
    for (c in 0..8) {
        if (c in 3..5) rows.bytes(count) { i, x -> d[i * 9 + c] = x.toByte() / 127.0 }
        else rows.words(count) { i, x -> d[i * 9 + c] = x / 32767.0 * 1.2 }
    }
    rows.words(triangles.size) { i, x -> triangles[i] = x.toShort() }
    return ReadyMesh(vertices, triangles)
}
