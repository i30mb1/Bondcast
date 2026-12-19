package n7.bondcast.stream

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Когда просить у кодера ключевой кадр после того, как SRT выбросил опоздавшие пакеты: без них картинка у
 * зрителя разбита до следующего ключевого, а по расписанию его ждать до 2 с.
 *
 * Ключевой кадр в разы тяжелее обычного. Попроси его, пока сеть забита, — он ляжет в ту же очередь, опоздает
 * и разобьёт картинку снова. Поэтому просим, когда выбросы прекратились и очередь похудела вдвое.
 */
internal class KeyFrameAfterLoss(private val time: TimeSource = TimeSource.Monotonic) {

    private var drops = -1
    private var bufferAtLoss = 0
    private var lostAt: TimeMark? = null
    private var askedAt: TimeMark? = null

    /** Новое соединение: счётчик выброшенных считает заново. */
    fun reset() {
        drops = -1
        lostAt = null
    }

    /** Свежий замер. true — пора просить ключевой кадр. */
    fun onStats(dropTotal: Int, sndBufferMs: Int): Boolean {
        val before = drops
        drops = dropTotal
        if (before < 0) return false
        if (dropTotal > before) {
            // очередь к этому замеру уже могла похудеть за счёт выброшенного — помним худшее
            bufferAtLoss = maxOf(sndBufferMs, if (lostAt == null) 0 else bufferAtLoss)
            lostAt = time.markNow()
            return false
        }
        val lost = lostAt ?: return false
        if (lost.elapsedNow() >= SCHEDULED) {
            // ключевой кадр по расписанию уже прошёл, просить нечего
            lostAt = null
            return false
        }
        if (sndBufferMs > maxOf(bufferAtLoss / 2, DRAINED_MS)) return false
        if (askedAt?.let { it.elapsedNow() < MIN_INTERVAL } == true) return false
        lostAt = null
        askedAt = time.markNow()
        return true
    }

    private companion object {
        /** Интервал ключевых кадров у обеих платформ. */
        val SCHEDULED = 2.seconds
        val MIN_INTERVAL = 1.seconds

        /** Столько лежит в очереди и при здоровой сети: ждать меньшего незачем. */
        const val DRAINED_MS = 200
    }
}
