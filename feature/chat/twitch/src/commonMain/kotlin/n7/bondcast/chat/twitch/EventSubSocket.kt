package n7.bondcast.chat.twitch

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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import n7.bondcast.logging.Log

/**
 * Одно WebSocket-соединение EventSub: живёт от open() до обрыва. На реконнект менеджер
 * создаёт новый экземпляр (как ObsClient). Кадры слать НЕЛЬЗЯ — подписки только через Helix.
 *
 * @param scope где крутится чтение сокета; отмена scope рвёт соединение.
 */
internal class EventSubSocket(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val url: String,
) {

    // канал, а не SharedFlow: уведомления между welcome и подпиской менеджера не теряются
    private val _notifications = Channel<EventSubNotification>(capacity = 256)
    val notifications: Flow<EventSubNotification> = _notifications.receiveAsFlow()

    /** session_id из session_welcome. */
    val sessionId: CompletableDeferred<String> = CompletableDeferred()

    /** reconnect_url из session_reconnect (плавная миграция, подписки сохраняются). */
    val reconnectUrl: CompletableDeferred<String> = CompletableDeferred()

    /** Причина обрыва (null — штатное закрытие). */
    val closed: CompletableDeferred<Throwable?> = CompletableDeferred()

    private var socket: DefaultClientWebSocketSession? = null
    private var reader: Job? = null

    /** Рукопожатие WebSocket; дальше кадры читает корутина в [scope]. */
    suspend fun open() {
        try {
            val session = http.webSocketSession(url)
            socket = session
            reader = scope.launch { read(session) }
        } catch (e: Throwable) {
            finish(e)
            throw e
        }
    }

    fun close() {
        val session = socket
        reader?.cancel()
        if (session != null) {
            // кадр закрытия шлём в области клиента: scope к этому моменту может быть уже отменён
            http.launch { runCatching { session.close(CloseReason(NORMAL_CLOSE.toShort(), "")) } }
        }
        finish(null)
    }

    private suspend fun read(session: DefaultClientWebSocketSession) {
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                try {
                    handle(frame.readText())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // битый кадр — соединению больше не верим, как webSocket.cancel() в OkHttp
                    finish(e)
                    session.cancel()
                    return
                }
            }
            val reason = runCatching { session.closeReason.await() }.getOrNull()
            finish(
                when {
                    reason == null -> IOException("соединение закрыто")
                    reason.code.toInt() == NORMAL_CLOSE -> null
                    else -> IOException("закрыт: ${reason.code} ${reason.message}")
                },
            )
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            // отменили не нас: движок Darwin при закрытии сервером иногда отменяет сам сокет, и об обрыве никто бы не узнал
            finish(IOException("соединение отменено"))
        } catch (e: Exception) {
            finish(e)
        }
    }

    private fun handle(text: String) {
        val json = parseObject(text)
        val metadata = json.obj("metadata")
        val payload = json.optObj("payload") ?: JsonObject(emptyMap())
        when (metadata.string("message_type")) {
            "session_welcome" -> sessionId.complete(payload.obj("session").string("id"))

            // живость держит ping WebSocket (pingIntervalMillis / pingInterval OkHttp)
            "session_keepalive" -> Unit

            "notification" -> _notifications.trySend(
                EventSubNotification(
                    type = payload.obj("subscription").string("type"),
                    event = payload.obj("event"),
                    messageId = metadata.optString("message_id"),
                    sentAtMs = metadata.optTimeMs("message_timestamp"),
                ),
            )

            "session_reconnect" -> reconnectUrl.complete(payload.obj("session").string("reconnect_url"))

            "revocation" -> Log.w(TAG, "подписка отозвана: ${payload.optObj("subscription")}")

            "session_disconnect" -> finish(IOException("session_disconnect"))
        }
    }

    private fun finish(cause: Throwable?) {
        if (!sessionId.isCompleted) sessionId.completeExceptionally(cause ?: IOException("сокет закрыт"))
        closed.complete(cause)
        // уже пришедшее дочитают, и поток уведомлений закончится сам
        _notifications.close()
    }

    private companion object {
        const val TAG = "EventSubSocket"
        const val NORMAL_CLOSE = 1000
    }
}
