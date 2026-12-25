package n7.bondcast.faces

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Место под одно лицо: держится, пока лицо в кадре, и ещё немного после. Номер [slot] — это и место его чисел и картинок в видеопамяти.
 *
 * Длины на лице меряем его высотой [size], поэтому далёкое и близкое выглядят одинаково.
 */
internal abstract class SlotFace(val slot: Int) {

    /** [ArtFace.id]; без [isUsed] ничего не значит. */
    var id = 0
        private set
    var isUsed = false
        private set

    /** Секунд с тех пор, как лицо пропало. */
    var lost = 0.0
        private set

    /** 1 — лицо в кадре; пропало — за [FADE_S] сходит в ноль, чтобы эффект не висел в воздухе. */
    var shown = 1.0
        private set
    val isSeen: Boolean get() = isUsed && shown > 0

    val landmarks = Floats(Face.MESH_POINTS * 3)

    // середина рта, сейчас и в прошлом кадре
    var x = 0.0
        private set
    var y = 0.0
        private set
    var lastX = 0.0
        private set
    var lastY = 0.0
        private set

    // скорость головы, пикселей в секунду
    var speedX = 0.0
        private set
    var speedY = 0.0
        private set

    /** Высота лица, от точки 10 до 152. */
    var size = 1.0
        private set

    // ось поперёк лица на экране; ось вниз — (−axisY, axisX)
    var axisX = 1.0
        private set
    var axisY = 0.0
        private set

    // оси лица в пространстве, единичные; глубина, как у точек, — от зрителя
    val axisAcross = DoubleArray(3)
    val axisDown = DoubleArray(3)

    // нормаль лица; глубина тоже от зрителя
    var normalX = 0.0
        private set
    var normalY = 0.0
        private set
    var normalZ = 1.0
        private set

    /** Глубина ушей: от неё считаем высоту к зрителю. */
    val earZ: Double get() = (landmarks[FaceMesh.EAR_LEFT * 3 + 2] + landmarks[FaceMesh.EAR_RIGHT * 3 + 2]) / 2

    // середина головы на экране
    val headX: Double get() = (landmarks[FaceMesh.EAR_LEFT * 3] + landmarks[FaceMesh.EAR_RIGHT * 3]) / 2
    val headY: Double get() = (landmarks[FaceMesh.FOREHEAD * 3 + 1] + landmarks[FaceMesh.CHIN_TIP * 3 + 1]) / 2

    /** Место снова свободно. */
    open fun forget() {
        isUsed = false
        lost = 0.0
        shown = 1.0
        x = 0.0
        y = 0.0
        lastX = 0.0
        lastY = 0.0
        speedX = 0.0
        speedY = 0.0
    }

    /** @param isSudden лицо появилось посреди показа: эффект на нём проявляем плавно. @param dt секунд с прошлого кадра, как есть. */
    open fun update(id: Int, mesh: FloatArray, dt: Double, isSudden: Boolean) {
        this.id = id
        mesh.copyInto(landmarks.raw, 0, 0, landmarks.size)
        measure()
        follow(dt)
        if (!isUsed) shown = if (isSudden) 0.0 else 1.0
        isUsed = true
        shown = min(1.0, shown + dt / RETURN_S)
        lost = 0.0
    }

    private fun measure() {
        for (i in 0..2) {
            axisAcross[i] = landmarks[FaceMesh.EAR_RIGHT * 3 + i] - landmarks[FaceMesh.EAR_LEFT * 3 + i]
            axisDown[i] = landmarks[FaceMesh.CHIN_TIP * 3 + i] - landmarks[FaceMesh.FOREHEAD * 3 + i]
        }
        size = length(axisDown[0], axisDown[1], axisDown[2]).orOne()
        unit(axisAcross)
        // вниз — под прямым углом к первой
        val k = axisDown[0] * axisAcross[0] + axisDown[1] * axisAcross[1] + axisDown[2] * axisAcross[2]
        for (i in 0..2) axisDown[i] -= axisAcross[i] * k
        unit(axisDown)
        normalX = axisAcross[2] * axisDown[1] - axisAcross[1] * axisDown[2]
        normalY = axisAcross[0] * axisDown[2] - axisAcross[2] * axisDown[0]
        normalZ = axisAcross[1] * axisDown[0] - axisAcross[0] * axisDown[1]
        val e = length(axisAcross[0], axisAcross[1]).orOne()
        axisX = axisAcross[0] / e
        axisY = axisAcross[1] / e
    }

    private fun unit(v: DoubleArray) {
        val l = length(v[0], v[1], v[2]).orOne()
        for (i in 0..2) v[i] /= l
    }

    private fun follow(dt: Double) {
        val toX = middle(0)
        val toY = middle(1)
        // вернулось в другом месте — это не рывок головы
        val isSame = isUsed && lost == 0.0
        lastX = if (isSame) x else toX
        lastY = if (isSame) y else toY
        x = toX
        y = toY
        speedX = (x - lastX) / dt
        speedY = (y - lastY) / dt
    }

    /** Середина рта по одной из осей. */
    protected fun middle(axis: Int): Double = (
        landmarks[FaceMesh.MOUTH_LEFT * 3 + axis] + landmarks[FaceMesh.MOUTH_RIGHT * 3 + axis] +
            landmarks[FaceMesh.LIP_TOP * 3 + axis] + landmarks[FaceMesh.LIP_BOTTOM * 3 + axis]
        ) / 4

    /** Лица в кадре нет: оно стоит, где было. */
    fun hold(dt: Double) {
        lost += dt
        shown = max(0.0, shown - dt / FADE_S)
        lastX = x
        lastY = y
        speedX = 0.0
        speedY = 0.0
    }

    /** Насколько далеко нос другого лица, в высотах этого. */
    fun distanceTo(mesh: FloatArray): Double {
        val o = FaceMesh.NOSE * 3
        return length(mesh[o] - landmarks[o], mesh[o + 1] - landmarks[o + 1]) / size
    }

    /** Точка в осях лица, от середины рта. */
    fun across(i: Int): Double = ((landmarks[i * 3] - x) * axisX + (landmarks[i * 3 + 1] - y) * axisY) / size

    fun down(i: Int): Double = ((landmarks[i * 3 + 1] - y) * axisX - (landmarks[i * 3] - x) * axisY) / size

    /** Обратно на экран. */
    fun screenX(across: Double, down: Double): Double = x + (across * axisX - down * axisY) * size

    fun screenY(across: Double, down: Double): Double = y + (across * axisY + down * axisX) * size

    private companion object {
        /** Слежение и само держит пропавшее лицо до 0,3 с. */
        const val FADE_S = .3
        const val RETURN_S = .15
    }
}

/**
 * Раздаёт лицам места: номер в слежении держит за собой место, а вернувшееся под новым номером находит своё.
 *
 * @param onFree место освободилось: стереть то, что лежит в нём отдельно от лица
 */
internal class FaceSlots<F : SlotFace>(private val faces: Array<F>, private val onFree: (F) -> Unit = {}) {

    private val taken = BooleanArray(faces.size)

    /** @param t секунды от начала показа. @param dt с прошлого кадра, как есть. */
    fun track(seen: List<ArtFace>, t: Double, dt: Double) {
        taken.fill(false)
        for (i in seen.indices) {
            val f = known(seen[i].id) ?: continue
            taken[f.slot] = true
            f.update(seen[i].id, seen[i].mesh, dt, isSudden = false)
        }
        for (i in seen.indices) {
            if (known(seen[i].id) != null) continue
            val f = place(seen[i].mesh) ?: continue
            taken[f.slot] = true
            f.update(seen[i].id, seen[i].mesh, dt, isSudden = t > SUDDEN_S)
        }
        for (f in faces) {
            if (!f.isUsed) continue
            if (!taken[f.slot]) f.hold(dt)
            if (f.lost > FORGET_S) free(f)
        }
    }

    private fun known(id: Int): F? {
        for (f in faces) if (f.isUsed && f.id == id) return f
        return null
    }

    /** Место новому номеру: то же лицо, если нашлось рядом с потерянным; пустое; занятое тем, кого уже не видно. */
    private fun place(mesh: FloatArray): F? {
        var best: F? = null
        var nearest = SAME_FACE
        for (f in faces) {
            if (!f.isUsed || taken[f.slot]) continue
            val distance = f.distanceTo(mesh)
            if (distance >= nearest) continue
            nearest = distance
            best = f
        }
        if (best != null) return best
        for (f in faces) if (!f.isUsed) return f
        for (f in faces) if (!taken[f.slot] && f.shown == 0.0 && f.lost > (best?.lost ?: 0.0)) best = f
        return best?.also(::free)
    }

    private fun free(f: F) {
        f.forget()
        onFree(f)
    }

    private companion object {
        /** Лицо ближе стольких высот к потерянному — то же самое. */
        const val SAME_FACE = 1.3

        /** К этому времени улетели и последние капли пропавшего лица. */
        const val FORGET_S = 1.6

        /** До этого эффекта на лице ещё не видно, и проявлять его плавно незачем. */
        const val SUDDEN_S = .1
    }
}

/** Кого рисовать, от дальних к близким: первые [count] в [faces]. */
internal class FaceQueue<F : SlotFace>(private val all: Array<F>) {

    val faces: Array<F> = all.copyOf()
    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun sort() {
        count = 0
        for (f in all) {
            if (!f.isSeen) continue
            var at = count++
            while (at > 0 && faces[at - 1].size > f.size) {
                faces[at] = faces[at - 1]
                at--
            }
            faces[at] = f
        }
    }
}

/** Случайное число показа, меньше [limit], — из того, где стоит первое лицо: так его повторит и образец. */
internal fun pickShow(mesh: FloatArray, limit: Int = 65536): Int =
    floor(hash(grain(mesh[FaceMesh.LIP_TOP * 3]), grain(mesh[FaceMesh.LIP_TOP * 3 + 1])) * limit).toInt()

private fun grain(x: Float): Int = floor(x * 64.0 + .5).toInt()
