package n7.bondcast.faces

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Лица между разборами кадра. Модель смотрит не каждый кадр и отвечает с опозданием, а эффект должен сидеть на лице ровно:
 * точки сглаживаются, а пропавшее на миг лицо держится ещё [HOLD_NS]. Кадр придержали до ответа модели — точки берутся между двумя
 * разборами и сидят точно; нет — доводятся до времени кадра по скорости, и на резком повороте это промах.
 *
 * [update] зовёт поток разбора, [at] — поток рисования.
 */
public class FaceTracker {

    @Volatile
    private var tracks: List<Track> = emptyList()
    private var nextId = 1

    /** Время последнего разобранного кадра, 0 — разборов не было. */
    @Volatile
    public var latestNs: Long = 0L
        private set

    /** @param timeNs время кадра, на котором лица нашлись, а не время ответа. */
    public fun update(faces: List<Face>, timeNs: Long) {
        val free = tracks.filter { timeNs - it.seenAt <= HOLD_NS }.toMutableList()
        val updated = ArrayList<Track>(faces.size)
        for (face in faces.sortedByDescending { it.radius }) {
            val same = free.minByOrNull { it.distanceTo(face) }?.takeIf { it.distanceTo(face) < MAX_JUMP }
            // сетка появилась или пропала — сглаживать нечего
            if (same == null || same.points.size != face.points.size) {
                updated += Track(nextId++, face.points.copyOf(), FloatArray(face.points.size), timeNs, timeNs)
            } else {
                free -= same
                updated += same.next(face, timeNs)
            }
        }
        tracks = updated + free
        latestNs = timeNs
    }

    /** Лица на момент [timeNs], крупные первыми. */
    public fun at(timeNs: Long): List<Face> = tracks
        .filter { timeNs - it.seenAt <= HOLD_NS && timeNs >= it.bornAt }
        .map { it.at(timeNs) }
        .sortedByDescending { it.radius }

    public fun clear() {
        tracks = emptyList()
        latestNs = 0L
    }

    private class Track(
        val id: Int,
        val points: FloatArray,
        val speed: FloatArray,
        val seenAt: Long,
        val bornAt: Long,
        /** Прошлые разборы, старые первыми: придержанному кадру нужны они, а не последний. */
        val past: List<Track> = emptyList(),
    ) {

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
            return Track(id, points, speed, timeNs, bornAt, past.takeLast(PAST - 1) + Track(id, this.points, this.speed, seenAt, bornAt))
        }

        fun at(timeNs: Long): Face {
            if (timeNs < seenAt && past.isNotEmpty()) return between(timeNs)
            val ahead = ((timeNs - seenAt) / 1e9f).coerceIn(0f, MAX_AHEAD_S)
            // дрожь стоящего лица в скорость тоже попадает — медленное не доводим
            val moving = hypot(speed[0], speed[1]) / face.radius
            val trust = ((moving - STILL) / STILL).coerceIn(0f, 1f) * ahead
            return if (trust == 0f) face else Face(id, FloatArray(points.size) { points[it] + speed[it] * trust })
        }

        private fun between(timeNs: Long): Face {
            val i = past.indexOfLast { it.seenAt <= timeNs }
            if (i < 0) return past.first().face
            val from = past[i]
            val to = past.getOrNull(i + 1) ?: this
            val share = (timeNs - from.seenAt).toFloat() / (to.seenAt - from.seenAt)
            return Face(id, FloatArray(points.size) { from.points[it] + (to.points[it] - from.points[it]) * share })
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
        private const val BETA = 6f
        private const val STILL = 0.4f

        /** Кадр придерживают не дольше трёх, разборов за это время столько же. */
        private const val PAST = 4
    }
}
