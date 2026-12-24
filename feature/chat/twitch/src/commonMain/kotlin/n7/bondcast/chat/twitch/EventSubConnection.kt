package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import n7.bondcast.logging.Log
import kotlin.math.min

/** Фаза мультиплекс-соединения EventSub. */
public sealed interface EventSubState {
    public data object Idle : EventSubState
    public data object Connecting : EventSubState
    public data object Live : EventSubState
    public data class Reconnecting(val attempt: Int, val reason: String?) : EventSubState
}

/**
 * Один WebSocket EventSub на все фичи: чат и заказы за баллы. Держит
 * декларативный реестр подписок и идемпотентно переигрывает их при обрыве, крутит
 * реконнект с backoff (как ObsController). Плавный session_reconnect — без пере-создания.
 * Соединение принадлежит одному пользователю: чужих подписок Twitch в нём не принимает, поэтому
 * при выходе или входе под другим аккаунтом оно закрывается.
 *
 * [http] — с установленным плагином WebSockets (и ping, чтобы полумёртвый линк всплыл обрывом).
 * Снаружи создаётся платформенной фабрикой: на Android — `EventSubConnection(session, okHttp)`.
 */
public class EventSubConnection internal constructor(
    private val session: TwitchSession,
    private val http: HttpClient,
    clientId: String = TwitchConfig.CLIENT_ID,
    private val initialUrl: String = INITIAL_URL,
) {

    private val api = TwitchApi(http, clientId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val registry = MutableStateFlow<List<EventSubSubscription>>(emptyList())

    private val _notifications = MutableSharedFlow<EventSubNotification>(extraBufferCapacity = 256)
    internal val notifications: SharedFlow<EventSubNotification> = _notifications.asSharedFlow()

    private val _state = MutableStateFlow<EventSubState>(EventSubState.Idle)
    public val state: StateFlow<EventSubState> = _state.asStateFlow()

    private val sessionJob = MutableStateFlow<Job?>(null)

    /** Зовут и чат, и награды, порой разом: соединение всё равно одно. */
    public fun start() {
        val fresh = scope.launch(start = CoroutineStart.LAZY) { followUser() }
        while (true) {
            val current = sessionJob.value
            if (current != null && !current.isCompleted) {
                fresh.cancel()
                return
            }
            if (sessionJob.compareAndSet(current, fresh)) break
        }
        fresh.start()
    }

    public fun stop() {
        sessionJob.getAndUpdate { null }?.cancel()
        _state.value = EventSubState.Idle
    }

    public fun close() {
        scope.cancel()
    }

    /** Добавить подписку в реестр; если сессия жива — создастся сразу. Идемпотентно по key. */
    internal fun register(subscription: EventSubSubscription) {
        registry.update { current -> if (current.any { it.key == subscription.key }) current else current + subscription }
    }

    private suspend fun followUser() {
        session.authState.map { session.userId }.distinctUntilChanged().collectLatest { userId ->
            registry.update { all -> all.filter { it.userId == userId } }
            _state.value = EventSubState.Idle
            if (userId == null) return@collectLatest
            // пустое соединение Twitch закрывает сам — ждём, пока кому-то понадобится
            registry.first { all -> all.any { it.userId == userId } }
            runSession(EventSubSubscriber(api, session, registry, userId))
        }
    }

    private suspend fun runSession(subscriber: EventSubSubscriber): Unit = coroutineScope {
        var url = initialUrl
        var attempt = 0
        // прежнее соединение при переезде: Twitch шлёт в него, пока новое не поздоровалось
        var old: Line? = null
        while (true) {
            _state.value = EventSubState.Connecting
            val socket = EventSubSocket(http, this, url)
            var next: String? = null
            var failure: Throwable? = null
            try {
                withTimeout(CONNECT_TIMEOUT_MS) { socket.open() }
                val sessionId = withTimeout(WELCOME_TIMEOUT_MS) { socket.sessionId.await() }
                old?.finish()
                old = null
                val pump = launch { socket.notifications.collect { _notifications.tryEmit(it) } }
                val subscribing = launch {
                    subscriber.run(sessionId) {
                        attempt = 0
                        _state.value = EventSubState.Live
                    }
                }
                val outcome = select<Outcome> {
                    socket.reconnectUrl.onAwait { Outcome.Reconnect(it) }
                    socket.closed.onAwait { Outcome.Closed(it) }
                }
                subscribing.cancelAndJoin()
                when (outcome) {
                    is Outcome.Reconnect -> {
                        next = outcome.url
                        old = Line(socket, pump)
                    }

                    is Outcome.Closed -> failure = outcome.cause
                }
            } catch (cancellation: CancellationException) {
                // таймаут рукопожатия — тоже CancellationException, но сессию не отменяли
                if (!currentCoroutineContext().isActive) throw cancellation
                failure = cancellation
                Log.w(TAG, "сессия EventSub оборвалась: $cancellation")
            } catch (e: Exception) {
                failure = e
                Log.w(TAG, "сессия EventSub оборвалась: $e")
            } finally {
                if (next == null) {
                    socket.close()
                    old?.socket?.close()
                    old = null
                }
            }
            if (next != null) {
                url = next
                continue
            }
            subscriber.reset()
            url = initialUrl
            attempt++
            val backoff = min(MAX_BACKOFF, 1 shl min(attempt, BACKOFF_SHIFT_CAP))
            _state.value = EventSubState.Reconnecting(attempt, failure?.message)
            delay(backoff * 1000L)
        }
    }

    /** Сокет и корутина, которая раздаёт его уведомления. */
    private class Line(val socket: EventSubSocket, private val pump: Job) {
        suspend fun finish() {
            socket.close()
            pump.join()
        }
    }

    private sealed interface Outcome {
        data class Reconnect(val url: String) : Outcome
        data class Closed(val cause: Throwable?) : Outcome
    }

    internal companion object {
        private const val TAG = "EventSubConn"
        internal const val INITIAL_URL = "wss://eventsub.wss.twitch.tv/ws"
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val WELCOME_TIMEOUT_MS = 10_000L
        private const val MAX_BACKOFF = 30
        private const val BACKOFF_SHIFT_CAP = 5

        /** Ping WebSocket: полумёртвый линк всплывёт обрывом, а не вечным ожиданием. */
        internal const val PING_MILLIS = 15_000L
    }
}
