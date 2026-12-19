package n7.bondcast.stream

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Сколько ждать перед следующей попыткой подключиться.
 *
 * Пауза растёт только до 5 с: каждая лишняя секунда здесь — чёрный экран у зрителя, а попытка раз в 5 с
 * никого не грузит, даже если адрес или пароль неверны.
 *
 * Сразу после обрыва пауза короткая и не растёт: сервер ещё 5 с держит старый эфир и отвечает новому
 * «занято» — это не повод ждать дольше.
 */
internal class ReconnectPause(private val time: TimeSource = TimeSource.Monotonic) {

    /** Какая по счёту попытка после последнего настоящего эфира; первая — 1. */
    var attempt: Int = 0
        private set

    private var steps = 0
    private var liveSince: TimeMark? = null

    // пишет корутина замеров, читает корутина эфира
    @Volatile
    private var deliveredBytes = 0L
    private var lostAt: TimeMark? = null

    fun onLive() {
        deliveredBytes = 0L
        liveSince = time.markNow()
    }

    /** Свежий замер живого соединения. У RTMP замеров нет. */
    fun onStats(stats: StreamStats) {
        // наибольшее: в конце обрыва выбрасывается и то, что отправить не успели, и оценка падает
        deliveredBytes = maxOf(deliveredBytes, stats.confirmedBytesTotal)
    }

    /** Соединение кончилось: оборвалось или его закрыли, чтобы подключиться с другой задержкой. */
    fun onLiveEnded() {
        val since = liveSince ?: return
        liveSince = null
        // «Занято» и отказ в публикации приходят уже после рукопожатия, то есть тоже выглядят как короткий
        // эфир. Прими его за настоящий — и постоянный отказ превратился бы в попытку каждую секунду.
        // Различаем по данным, а не по времени: на плохом месте и восемь секунд картинки — настоящий эфир.
        if (deliveredBytes < REAL_LIVE_BYTES && since.elapsedNow() < REAL_LIVE) return
        attempt = 0
        steps = 0
        lostAt = time.markNow()
    }

    fun next(): Duration {
        attempt++
        val lost = lostAt
        if (lost != null && lost.elapsedNow() < SERVER_BUSY) return BUSY_PAUSE
        return PAUSES[steps].also { if (steps < PAUSES.lastIndex) steps++ }
    }

    private companion object {
        /**
         * Столько сервер до отказа принять не успевает. «Занято» и мгновенный отказ SRS — ноль байт, а пока он
         * секунду спрашивал разрешение у другого сервера, принял 11 КБ при 400 кбит/с. Больше брать нельзя:
         * на плохом месте битрейт низкий, и короткий настоящий эфир до порога не дорос бы. 400 кбит/с — это 3 с.
         */
        const val REAL_LIVE_BYTES = 128 * 1024L

        /** Для RTMP: там доставленное не видно. */
        val REAL_LIVE = 10.seconds

        // 5 с таймаута на сервере и запас: телефон может заметить обрыв раньше него
        val SERVER_BUSY = 8.seconds
        val BUSY_PAUSE = 1.seconds
        val PAUSES = listOf(2.seconds, 4.seconds, 5.seconds)
    }
}

/**
 * Ждёт [pause], но просыпается сразу, как появилась сеть.
 *
 * @param arrivals сколько раз с начала эфира появлялась сеть, см. [linkArrivals].
 * @param seen сколько было перед неудачной попыткой: сеть, поднявшаяся посреди неё, тоже повод не ждать.
 */
internal suspend fun awaitRetry(pause: Duration, arrivals: StateFlow<Int>, seen: Int) {
    // мигающая сеть не должна разгонять попытки
    val gap = minOf(pause, MIN_GAP)
    delay(gap)
    withTimeoutOrNull(pause - gap) { arrivals.first { it != seen } }
}

private val MIN_GAP = 500.milliseconds
