package n7.bondcast.stream

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import n7.bondcast.settings.StreamSettings
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Молчание сервера считает обрывом: [awaitDisconnect] возвращается, и дальше всё идёт обычным путём переподключения.
 * Почему на саму libsrt надеяться нельзя — см. [AckWatchdog].
 *
 * Статистику опрашивает контроллер, отдельного таймера здесь нет. У RTMP её не бывает, там сторож молчит.
 */
internal class StreamEngineWithAckWatchdog(
    private val delegate: StreamEngine,
    private val time: TimeSource,
) : StreamEngine by delegate {

    // статистику читает корутина замеров, соединение открывает и ждёт корутина эфира
    @Volatile
    private var watchdog: AckWatchdog? = null
    private val silent = MutableStateFlow(false)

    /** Сколько сервер молчит в этом соединении или молчал в прошлом, если новое ещё не открылось. */
    val silence: Duration get() = watchdog?.silence ?: Duration.ZERO

    override val lastError: Throwable?
        get() = watchdog?.takeIf { silent.value }
            ?.let { IllegalStateException("no acknowledgements for ${it.limit.inWholeSeconds} s") }
            ?: delegate.lastError

    override suspend fun startStream(settings: StreamSettings) {
        watchdog = null
        silent.value = false
        delegate.startStream(settings)
        watchdog = AckWatchdog(settings.latencyMs, time)
    }

    override suspend fun readStats(): StreamStats? = delegate.readStats()?.also { stats ->
        if (watchdog?.onStats(stats) == true) silent.value = true
    }

    override suspend fun awaitDisconnect() {
        merge(
            flow { emit(delegate.awaitDisconnect()) },
            silent.filter { it }.map { },
        ).first()
    }
}
