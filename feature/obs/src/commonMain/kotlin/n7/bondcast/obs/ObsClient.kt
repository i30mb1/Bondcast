package n7.bondcast.obs

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Одно WebSocket-соединение с obs-websocket v5: живёт от connect() до обрыва.
 * На каждый реконнект контроллер создаёт новый экземпляр — так нет протухшего состояния.
 *
 * @param scope где крутится чтение сокета; отмена scope рвёт соединение.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ObsClient(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val host: String,
    private val port: Int,
    private val password: String,
) {
    private val _events = MutableSharedFlow<Pair<String, JsonObject>>(extraBufferCapacity = 64)

    /** События OBS (op 5): eventType → eventData. */
    val events: SharedFlow<Pair<String, JsonObject>> = _events.asSharedFlow()

    /** Аналог engine.awaitDisconnect(): завершается причиной обрыва (null — штатное закрытие). */
    val closed: CompletableDeferred<Throwable?> = CompletableDeferred()

    private val identified = CompletableDeferred<Unit>()

    // ответы приходят из чтения сокета, запросы шлют другие корутины — карта меняется целиком заменой
    private val pending = AtomicReference<Map<String, CompletableDeferred<JsonObject>>>(emptyMap())
    private var socket: DefaultClientWebSocketSession? = null
    private var reader: Job? = null

    /** Подключение и рукопожатие Hello → Identify → Identified. */
    suspend fun connect() {
        try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                val session = http.webSocketSession(host = host, port = port, path = "/")
                socket = session
                reader = scope.launch { read(session) }
                identified.await()
            }
        } catch (e: TimeoutCancellationException) {
            close()
            // обычной ошибкой: отмену контроллер принял бы за закрытую панель и больше не пробовал
            throw IOException("OBS не отвечает", e)
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    /** Запрос op 6 → ответ op 7; кидает ObsRequestException, если OBS отказал. */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun request(type: String, data: JsonObject? = null): JsonObject {
        val id = Uuid.random().toString()
        val deferred = CompletableDeferred<JsonObject>()
        updatePending { it + (id to deferred) }
        try {
            val session = socket ?: throw IOException("нет соединения")
            runCatching { session.send(Frame.Text(requestJson(type, id, data))) }
                .onFailure { if (it is CancellationException) throw it else throw IOException("сокет закрыт", it) }
            val responseData = withTimeout(REQUEST_TIMEOUT_MS) { deferred.await() }
            return unwrapResponse(responseData)
        } finally {
            updatePending { it - id }
        }
    }

    fun close() {
        val session = socket
        reader?.cancel()
        if (session != null) {
            scope.launch(NonCancellable) { runCatching { session.close(CloseReason(NORMAL_CLOSE.toShort(), "")) } }
        }
        finish(null)
    }

    private suspend fun read(session: DefaultClientWebSocketSession) {
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                try {
                    handle(session, frame.readText())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // битый протокол или пустой пароль при требуемой аутентификации
                    finish(e)
                    withContext(NonCancellable) { runCatching { session.close() } }
                    return
                }
            }
            val reason = runCatching { session.closeReason.await() }.getOrNull()
            finish(reason?.let { closeCause(it.code.toInt(), it.message) } ?: IOException("соединение закрыто"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finish(e)
        }
    }

    private suspend fun handle(session: DefaultClientWebSocketSession, text: String) {
        val (op, d) = parseEnvelope(text)
        when (op) {
            OP_HELLO -> session.send(Frame.Text(identifyJson(d, password)))
            OP_IDENTIFIED -> identified.complete(Unit)
            OP_RESPONSE -> pending.load()[d.string("requestId")]?.complete(d)
            OP_EVENT -> _events.tryEmit(d.string("eventType") to d.obj("eventData"))
        }
    }

    private fun finish(cause: Throwable?) {
        identified.completeExceptionally(cause ?: IOException("соединение закрыто"))
        closed.complete(cause)
        val waiting = pending.exchange(emptyMap())
        waiting.values.forEach { it.completeExceptionally(cause ?: IOException("соединение закрыто")) }
    }

    private inline fun updatePending(transform: (Map<String, CompletableDeferred<JsonObject>>) -> Map<String, CompletableDeferred<JsonObject>>) {
        while (true) {
            val current = pending.load()
            if (pending.compareAndSet(current, transform(current))) return
        }
    }

    private fun closeCause(code: Int, reason: String): Throwable? = when (code) {
        CLOSE_AUTH_FAILED -> ObsAuthException("OBS отверг пароль")
        NORMAL_CLOSE -> null
        else -> IOException("OBS закрыл соединение: $code ${reason.ifEmpty { "" }}".trim())
    }

    private companion object {
        const val NORMAL_CLOSE = 1000
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val REQUEST_TIMEOUT_MS = 5_000L
    }
}
