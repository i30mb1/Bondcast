package n7.bondcast.faces

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Лица между разборами кадра. Модель смотрит не каждый кадр и отвечает с опозданием, а эффект должен сидеть на лице ровно:
 * точки сглаживаются, доводятся до времени кадра по скорости, а пропавшее на миг лицо держится ещё [HOLD_NS].
 *
 * [update] зовёт поток разбора, [at] — поток рисования.
 */
public class FaceTracker {

    @Volatile
    private var tracks: List<Track> = emptyList()
    private var nextId = 1

    /** @param timeNs время кадра, на котором лица нашлись, а не время ответа. */
    public fun update(faces: List<Face>, timeNs: Long) {
        val free = tracks.filter { timeNs - it.seenAt <= HOLD_NS }.toMutableList()
        val updated = ArrayList<Track>(faces.size)
        for (face in faces.sortedByDescending { it.radius }) {
            val same = free.minByOrNull { it.distanceTo(face) }?.takeIf { it.distanceTo(face) < MAX_JUMP }
            // сетка появилась или пропала — сглаживать нечего
            if (same == null || same.points.size != face.points.size) {
                updated += Track(nextId++, face.points.copyOf(), FloatArray(face.points.size), timeNs)
            } else {
                free -= same
                updated += same.next(face, timeNs)
            }
        }
        tracks = updated + free
    }

    /** Лица на момент [timeNs], крупные первыми. */
    public fun at(timeNs: Long): List<Face> = tracks
        .filter { timeNs - it.seenAt <= HOLD_NS }
        .map { it.at(timeNs) }
        .sortedByDescending { it.radius }

    public fun clear() {
        tracks = emptyList()
    }

    private class Track(val id: Int, val points: FloatArray, val speed: FloatArray, val seenAt: Long) {

        private val face = Face(id, points)

        /** Сдвиг в полуширинах головы: далёкому лицу прыгать на те же пиксели нельзя. */
        fun distanceTo(other: Face): Float =
            hypot(other.eyesX - face.eyesX, other.eyesY - face.eyesY) / maxOf(other.radius, face.radius)

        /** One Euro: стоящее лицо сглаживаем сильно, чтобы не дрожало, а быстрое — почти нет, чтобы не отставало. */
        fun next(found: Face, timeNs: Long): Track {
            val dt = ((timeNs - seenAt) / 1e9f).coerceIn(1e-3f, 1f)
            val points = FloatArray(points.size)
            val speed = FloatArray(points.size)
            for (i in points.indices) {
                val raw = (found.points[i] - this.points[i]) / dt
                speed[i] = this.speed[i] + (raw - this.speed[i]) * share(SPEED_CUTOFF, dt)
                val cutoff = MIN_CUTOFF + BETA * abs(speed[i]) / found.radius
                points[i] = this.points[i] + (found.points[i] - this.points[i]) * share(cutoff, dt)
            }
            return Track(id, points, speed, timeNs)
        }

        fun at(timeNs: Long): Face {
            val ahead = ((timeNs - seenAt) / 1e9f).coerceIn(0f, MAX_AHEAD_S)
            // дрожь стоящего лица в скорость тоже попадает — медленное не доводим
            val moving = hypot(speed[0], speed[1]) / face.radius
            val trust = ((moving - STILL) / STILL).coerceIn(0f, 1f) * ahead
            return if (trust == 0f) face else Face(id, FloatArray(points.size) { points[it] + speed[it] * trust })
        }

        private fun share(cutoff: Float, dt: Float): Float {
            val r = 2 * PI.toFloat() * cutoff * dt
            return r / (r + 1)
        }
    }

    internal companion object {
        const val HOLD_NS = 300_000_000L
        private const val MAX_JUMP = 1.6f
        private const val MAX_AHEAD_S = 0.1f
        private const val MIN_CUTOFF = 2.5f
        private const val SPEED_CUTOFF = 4f

        /** Скорость здесь — в полуширинах головы за секунду. */
        private const val BETA = 2.5f
        private const val STILL = 0.4f
    }
}
