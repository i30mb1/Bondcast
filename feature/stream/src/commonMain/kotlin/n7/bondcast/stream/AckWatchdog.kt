package n7.bondcast.stream

import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Замечает, что сервер перестал подтверждать приём.
 *
 * Сама libsrt ждёт 16 промежутков по «RTT + 4 разброса». При обычных 50 мс это 5 с, а когда очередь в сотовой сети
 * разогнала RTT до 20 с — четверть часа. Сервер всё это время давно закрыл соединение, его прощальный пакет потерялся,
 * сеть уже хорошая, а телефон шлёт в никуда и показывает «в эфире». Так было 19.12.2026.
 *
 * Считаем паузу между подтверждениями, а не их возраст: при RTT в десятки секунд они опаздывают, но идут непрерывно,
 * и рвать такой эфир незачем — новое соединение встанет в ту же очередь и не откроется вовсе.
 */
internal class AckWatchdog(latencyMs: Int, private val time: TimeSource) {

    /**
     * Закрытое соединение раньше этого не бросаем: сервер отдаёт то, что лежит в его буфере, и ещё 5 с ждёт данных
     * (в SRS это число зашито). Запас сверху — на подтверждения, застрявшие по дороге назад: на прогулке 19.12.2026
     * эфир ожил после паузы около 7,5 с.
     */
    val limit: Duration = (max(latencyMs, SERVER_BUFFER_MS) + SERVER_TIMEOUT_MS + MARGIN_MS).milliseconds

    private var heardAt: TimeMark = time.markNow()
    private var last: StreamStats? = null

    /** @return true — подтверждений нет дольше [limit], соединение мертво. */
    fun onStats(stats: StreamStats): Boolean {
        val prev = last
        last = stats
        if (prev == null || prev.heardTill(stats)) {
            heardAt = time.markNow()
            return false
        }
        return heardAt.elapsedNow() >= limit
    }

    /** От этого замера до [now] пришло подтверждение — или подтверждать было нечего. */
    private fun StreamStats.heardTill(now: StreamStats): Boolean {
        if (now.sndBufferMs == 0) return true
        val acks = now.acksTotal
        if (acks != null) return acks != acksTotal
        // Счётчика нет (мост iOS его пока не отдаёт) — судим по следам. RTT приносят сами подтверждения, без них он
        // застывает. На ровной сети он стоит на месте и с ними, зато там пуст буфер: без подтверждений ничего не
        // удаляется, и буфер упирается в возраст, с которого libsrt выбрасывает, а это не меньше секунды.
        return now.rttMs != rttMs || now.sndBufferMs in 0 until STUCK_BUFFER_MS
    }

    private companion object {
        /** Меньше этого наш сервер не держит, что бы телефон ни попросил: recvlatency в srs.conf. */
        const val SERVER_BUFFER_MS = 1_500
        const val SERVER_TIMEOUT_MS = 5_000
        const val MARGIN_MS = 3_500
        const val STUCK_BUFFER_MS = 900
    }
}
