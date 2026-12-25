package n7.bondcast.faces

import kotlin.math.hypot
import kotlin.math.max

/**
 * Точки, которые нужны эффектам. Нарочно немного: столько умеют и MediaPipe, и Vision, и описание эффекта одно на обе платформы.
 * Лево и право — как на картинке, а не как у человека.
 */
public enum class FacePart {
    EYE_LEFT,
    EYE_RIGHT,
    MOUTH_LEFT,
    MOUTH_RIGHT,
    SIDE_LEFT,
    SIDE_RIGHT,
    LIP_TOP,
    LIP_BOTTOM,
    NOSE,
    CHIN,
    FOREHEAD,
}

/**
 * Лицо в пикселях вертикального кадра эфира. [points] — x и y подряд, по [FacePart.ordinal], а за ними, если платформа умеет, вся сетка
 * MediaPipe: x, y и глубина каждой из [MESH_POINTS] точек. Одним массивом — чтобы сглаживание вело их вместе.
 */
public class Face(public val id: Int, internal val points: FloatArray) {

    init {
        require(points.size == SIZE || points.size == SIZE + MESH_POINTS * 3) { "чисел ${points.size}, нужно $SIZE или с сеткой" }
    }

    public fun x(part: FacePart): Float = points[part.ordinal * 2]
    public fun y(part: FacePart): Float = points[part.ordinal * 2 + 1]

    public val hasMesh: Boolean get() = points.size > SIZE

    /** Сетка в [to]: x, y вниз и глубина (меньше — ближе к камере), в тех же пикселях. */
    public fun copyMesh(to: FloatArray) {
        points.copyInto(to, 0, SIZE, points.size)
    }

    public val eyesX: Float get() = (x(FacePart.EYE_LEFT) + x(FacePart.EYE_RIGHT)) / 2
    public val eyesY: Float get() = (y(FacePart.EYE_LEFT) + y(FacePart.EYE_RIGHT)) / 2
    public val mouthX: Float get() = (x(FacePart.MOUTH_LEFT) + x(FacePart.MOUTH_RIGHT)) / 2
    public val mouthY: Float get() = (y(FacePart.MOUTH_LEFT) + y(FacePart.MOUTH_RIGHT)) / 2

    /** Полуширина головы. В профиль ширина на картинке пропадает, а расстояние от глаз до рта остаётся. */
    public val radius: Float = max(
        hypot(x(FacePart.SIDE_RIGHT) - x(FacePart.SIDE_LEFT), y(FacePart.SIDE_RIGHT) - y(FacePart.SIDE_LEFT)) / 2,
        hypot(mouthX - eyesX, mouthY - eyesY),
    ).coerceAtLeast(1f)

    /** Куда у лица низ: единичный вектор от глаз ко рту. Угол берём по точкам, а не от модели: он уже с поворотом и зеркалом. */
    public val downX: Float
    public val downY: Float

    init {
        val dx = mouthX - eyesX
        val dy = mouthY - eyesY
        val length = hypot(dx, dy)
        downX = if (length > 1e-3f) dx / length else 0f
        downY = if (length > 1e-3f) dy / length else 1f
    }

    /** Насколько открыт рот: 0 — закрыт, около 0,5 — кричит. */
    public val mouthOpen: Float
        get() = hypot(x(FacePart.LIP_BOTTOM) - x(FacePart.LIP_TOP), y(FacePart.LIP_BOTTOM) - y(FacePart.LIP_TOP)) / radius

    /** Поворот головы вбок: −1 — смотрит влево, 1 — вправо, 0 — в камеру. */
    public val turn: Float
        get() {
            val midX = (x(FacePart.SIDE_LEFT) + x(FacePart.SIDE_RIGHT)) / 2
            val midY = (y(FacePart.SIDE_LEFT) + y(FacePart.SIDE_RIGHT)) / 2
            // вправо у лица — перпендикуляр к его низу
            val along = (x(FacePart.NOSE) - midX) * downY - (y(FacePart.NOSE) - midY) * downX
            return (along / radius).coerceIn(-1f, 1f)
        }

    /** То же лицо в кадре другого размера. */
    public fun scaled(by: Float): Face = Face(id, FloatArray(points.size) { points[it] * by })

    public companion object {
        internal val SIZE: Int = FacePart.entries.size * 2
        public const val MESH_POINTS: Int = 478

        /**
         * Собрать лицо из точек платформы. Парные точки можно дать в любом порядке: в зеркальном кадре и у перевёрнутого
         * телефона стороны меняются местами, и здесь они встают как на картинке.
         */
        public fun of(id: Int = 0, mesh: FloatArray? = null, point: (FacePart) -> Pair<Float, Float>): Face {
            val points = FloatArray(SIZE + (mesh?.size ?: 0))
            mesh?.copyInto(points, SIZE)
            for (part in FacePart.entries) {
                val (x, y) = point(part)
                points[part.ordinal * 2] = x
                points[part.ordinal * 2 + 1] = y
            }
            val face = Face(id, points)
            val acrossX = face.x(FacePart.EYE_RIGHT) - face.x(FacePart.EYE_LEFT)
            val acrossY = face.y(FacePart.EYE_RIGHT) - face.y(FacePart.EYE_LEFT)
            if (acrossX * face.downY - acrossY * face.downX >= 0) return face
            for (pair in PAIRS) for (axis in 0..1) {
                val a = pair * 2 + axis
                val b = a + 2
                points[a] = points[b].also { points[b] = points[a] }
            }
            return Face(id, points)
        }

        /**
         * Собрать лицо из сетки MediaPipe.
         *
         * @param points x, y вниз и глубина каждой из [MESH_POINTS] точек подряд, в пикселях картинки. MediaPipe отдаёт доли: x — ширины,
         * y — высоты, глубину — тоже ширины.
         * @param from с какого числа начинается это лицо, если их в массиве несколько.
         */
        public fun ofMesh(points: FloatArray, from: Int = 0): Face =
            of(mesh = points.copyOfRange(from, from + MESH_POINTS * 3)) { part ->
                val at = from + FaceMesh.PARTS.getValue(part) * 3
                points[at] to points[at + 1]
            }

        private val PAIRS = listOf(FacePart.EYE_LEFT, FacePart.MOUTH_LEFT, FacePart.SIDE_LEFT).map { it.ordinal }
    }
}
