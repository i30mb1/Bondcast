package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile

/** Одно соединение с Centrifugo второй версии: https://centrifugal.dev/docs/2/protocol. После обрыва нужно новое. */
internal class CentrifugoSocket private constructor(
    private val session: DefaultClientWebSocketSession,
    private val quietMs: Long,
    private val answerMs: Long,
) {

    private var lastId = 0

    /** Сколько кадров пришло. */
    @Volatile
    private var heard = 0

    /** Сообщения из кадра, который уже прочитали: сервер складывает по нескольку в один. */
    private val unread = ArrayDeque<JsonObject>()

    /** Номер этого соединения: на него выдают пропуск в канал. */
    lateinit var clientId: String
        private set

    suspend fun subscribe(channel: String, token: String) {
        ask(SUBSCRIBE) {
            put("channel", channel)
            put("token", token)
        }
    }

    /** Читает [channel], пока соединение живо. @throws IOException оборвалось, молчит или канал закрыли. */
    suspend fun listen(channel: String, onData: suspend (JsonObject) -> Unit): Nothing = coroutineScope {
        // отдельно от чтения: прерванное по времени чтение могло бы унести с собой донат
        launch { checkAlive() }
        while (true) {
            val message = next()
            message.child("error")?.let { throw IOException("отказ: $it") }
            val push = message.child("result")?.takeIf { it.text("channel") == channel } ?: continue
            when (push.text("type")?.toIntOrNull() ?: PUBLICATION) {
                PUBLICATION -> push.child("data")?.child("data")?.let { onData(it) }
                UNSUBSCRIBED -> throw IOException("канал закрыли")
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("чтение не кончается само")
    }

    /** Тишина бывает и часами, поэтому спрашиваем сами: жив — ответит. */
    private suspend fun checkAlive() {
        while (true) {
            var before = heard
            delay(quietMs)
            if (heard != before) continue
            before = heard
            send(PING) {}
            delay(answerMs)
            if (heard == before) throw IOException("соединение молчит")
        }
    }

    suspend fun close() {
        runCatching { session.close(CloseReason(CloseReason.Codes.NORMAL, "")) }
    }

    /** Чужие сообщения до ответа откладываем: первый донат может обогнать подтверждение. */
    private suspend fun ask(method: Int?, params: JsonObjectBuilder.() -> Unit): JsonObject = withTimeout(answerMs) {
        val id = send(method, params)
        val early = ArrayList<JsonObject>()
        var reply: JsonObject
        while (true) {
            reply = next()
            if (reply.text("id") == "$id") break
            early += reply
        }
        unread.addAll(0, early)
        reply.child("error")?.let { throw IOException("отказ: $it") }
        reply.child("result") ?: JsonObject(emptyMap())
    }

    private suspend fun send(method: Int?, params: JsonObjectBuilder.() -> Unit): Int {
        val id = ++lastId
        session.send(
            Frame.Text(
                buildJsonObject {
                    putJsonObject("params", params)
                    if (method != null) put("method", method)
                    put("id", id)
                }.toString(),
            ),
        )
        return id
    }

    private suspend fun next(): JsonObject {
        while (true) {
            unread.removeFirstOrNull()?.let { return it }
            val frame = session.incoming.receiveCatching().getOrNull() ?: throw IOException("соединение закрыто")
            heard++
            if (frame is Frame.Text) frame.readText().lineSequence().mapNotNullTo(unread, DonationJson::read)
        }
    }

    internal companion object {
        private const val SUBSCRIBE = 1
        private const val PING = 7
        private const val PUBLICATION = 0
        private const val UNSUBSCRIBED = 3

        /** @param token ключ соединения. Закрыть надо и то, что не открылось до конца. */
        suspend fun open(
            http: HttpClient,
            url: String,
            token: String,
            quietMs: Long = 25_000,
            answerMs: Long = 10_000,
        ): CentrifugoSocket {
            val socket = CentrifugoSocket(withTimeout(answerMs) { http.webSocketSession(url) }, quietMs, answerMs)
            try {
                val greeting = socket.ask(null) { put("token", token) }
                socket.clientId = greeting.text("client") ?: throw IOException("соединению не дали номер")
            } catch (e: Exception) {
                socket.close()
                throw if (e is CancellationException) e else IOException("не поздоровались: ${e.message}")
            }
            return socket
        }
    }
}
