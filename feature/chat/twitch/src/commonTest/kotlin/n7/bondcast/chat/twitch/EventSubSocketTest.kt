package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/**
 * EventSubSocket и EventSubConnection против живого WebSocket-сервера, который шлёт
 * сообщения как eventsub.wss.twitch.tv: welcome → notification → session_reconnect.
 */
class EventSubSocketTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient { install(ClientWebSockets) }
    private var server: EmbeddedServer<*, *>? = null

    @AfterTest
    fun tearDown() {
        scope.cancel()
        http.close()
        server?.stop(0, 0)
    }

    private fun startFakeEventSub(routes: Map<String, suspend DefaultWebSocketServerSession.(port: Int) -> Unit>): Int {
        var port = 0
        val engine = embeddedServer(CIO, port = 0) {
            install(ServerWebSockets)
            routing {
                routes.forEach { (path, handler) -> webSocket(path) { handler(port) } }
            }
        }.start(wait = false)
        server = engine
        port = runBlocking { engine.engine.resolvedConnectors().first().port }
        return port
    }

    private suspend fun DefaultWebSocketServerSession.holdOpen() {
        for (frame in incoming) Unit
    }

    @Test
    fun `welcome даёт session id — уведомление разбирается в тип и тело`(): Unit = runBlocking {
        val port = startFakeEventSub(
            mapOf(
                "/ws" to {
                    send(Frame.Text(welcome("s-1")))
                    send(Frame.Text(notification("channel.chat.message", "m-1")))
                    holdOpen()
                },
            ),
        )
        val socket = EventSubSocket(http, scope, "ws://127.0.0.1:$port/ws")
        withTimeout(10_000) {
            socket.open()
            assertEquals("s-1", socket.sessionId.await())
            val note = socket.notifications.first()
            assertEquals("channel.chat.message", note.type)
            assertEquals("m-1", note.event.string("message_id"))
            assertEquals("1", note.event.string("broadcaster_user_id"))
        }
        socket.close()
        assertNull(socket.closed.await())
    }

    @Test
    fun `session_reconnect отдаёт новый адрес`(): Unit = runBlocking {
        val port = startFakeEventSub(
            mapOf(
                "/ws" to {
                    send(Frame.Text(welcome("s-1")))
                    send(Frame.Text(reconnect("wss://eventsub.wss.twitch.tv/ws?id=next")))
                    holdOpen()
                },
            ),
        )
        val socket = EventSubSocket(http, scope, "ws://127.0.0.1:$port/ws")
        withTimeout(10_000) {
            socket.open()
            assertEquals("wss://eventsub.wss.twitch.tv/ws?id=next", socket.reconnectUrl.await())
        }
        socket.close()
    }

    @Test
    fun `сервер закрыл с кодом ошибки — closed с причиной и session id не дождаться`(): Unit = runBlocking {
        val port = startFakeEventSub(
            mapOf("/ws" to { close(CloseReason(4003, "connection unused")) }),
        )
        val socket = EventSubSocket(http, scope, "ws://127.0.0.1:$port/ws")
        withTimeout(10_000) {
            socket.open()
            val cause = assertIs<IOException>(socket.closed.await())
            // на iOS движок изредка теряет код закрытия — важно, что обрыв замечен
            assertTrue(cause.message.orEmpty().let { "4003" in it || "отменено" in it }, "$cause")
            assertIs<IOException>(runCatching { socket.sessionId.await() }.exceptionOrNull())
        }
    }

    @Test
    fun `ни одно закрытие сервером не проходит незамеченным`(): Unit = runBlocking {
        // на iOS раз в сотню закрытий движок отменял сокет вместо прощания, и чат замолкал насовсем
        val port = startFakeEventSub(
            mapOf(
                "/ws" to {
                    send(Frame.Text(welcome("s-1")))
                    delay(20)
                    close(CloseReason(4003, "connection unused"))
                },
            ),
        )
        repeat(300) { attempt ->
            val socket = EventSubSocket(http, scope, "ws://127.0.0.1:$port/ws")
            socket.open()
            assertNotNull(withTimeoutOrNull(5_000) { socket.closed.await() }, "закрытие $attempt не замечено")
        }
    }

    @Test
    fun `битый кадр рвёт сокет`(): Unit = runBlocking {
        val port = startFakeEventSub(
            mapOf(
                "/ws" to {
                    send(Frame.Text("""{"metadata":{}}"""))
                    holdOpen()
                },
            ),
        )
        val socket = EventSubSocket(http, scope, "ws://127.0.0.1:$port/ws")
        withTimeout(10_000) {
            socket.open()
            assertIs<Throwable>(socket.closed.await())
        }
    }

    @Test
    fun `соединение переезжает по session_reconnect и продолжает отдавать уведомления`(): Unit = runBlocking {
        val port = startFakeEventSub(
            mapOf(
                "/ws" to { port ->
                    send(Frame.Text(welcome("s-1")))
                    send(Frame.Text(notification("channel.chat.message", "m-1")))
                    send(Frame.Text(reconnect("ws://127.0.0.1:$port/ws2")))
                    holdOpen()
                },
                "/ws2" to {
                    send(Frame.Text(welcome("s-2")))
                    send(Frame.Text(notification("channel.chat.message", "m-2")))
                    holdOpen()
                },
            ),
        )
        val connection = EventSubConnection(NoTokenSession, http, initialUrl = "ws://127.0.0.1:$port/ws")
        try {
            withTimeout(10_000) {
                // UNDISPATCHED: подписка на SharedFlow до start(), иначе первое уведомление можно пропустить
                val received = scope.async(start = CoroutineStart.UNDISPATCHED) { connection.notifications.take(2).toList() }
                connection.start()
                connection.register(EventSubSubscription("channel.chat.message", "1", JsonObject(emptyMap()), userId = "1"))
                val ids = received.await().map { it.event.string("message_id") }
                assertEquals(listOf("m-1", "m-2"), ids)
            }
        } finally {
            connection.close()
        }
    }

    /** Вход есть, а токена нет: подписки через Helix не создаются, сеть нужна только сокету. */
    private object NoTokenSession : TwitchSession {
        override val authState: StateFlow<TwitchAuthState> = MutableStateFlow(TwitchAuthState.LoggedIn("streamer"))
        override val userId: String? = "1"
        override val login: String? = "streamer"
        override fun startDeviceLogin() = Unit
        override fun logout() = Unit
        override suspend fun accessToken(): String? = null
        override suspend fun accessTokenInsteadOf(rejected: String): String? = null
        override suspend fun resolveUserId(login: String?): String? = null
        override suspend fun streamKey(): String? = null
        override suspend fun chatBadges(broadcasterId: String): Map<String, String> = emptyMap()
        override suspend fun chatters(broadcasterId: String, moderatorId: String): TwitchChatters? = null
    }

    private companion object {
        fun welcome(id: String) =
            """{"metadata":{"message_id":"w","message_type":"session_welcome"},"payload":{"session":{"id":"$id","status":"connected","keepalive_timeout_seconds":10,"reconnect_url":null}}}"""

        fun reconnect(url: String) =
            """{"metadata":{"message_id":"r","message_type":"session_reconnect"},"payload":{"session":{"id":"s","status":"reconnecting","reconnect_url":"$url"}}}"""

        fun notification(type: String, messageId: String) =
            """{"metadata":{"message_id":"n-$messageId","message_type":"notification","subscription_type":"$type"},""" +
                """"payload":{"subscription":{"id":"sub","type":"$type","version":"1"},""" +
                """"event":{"broadcaster_user_id":"1","message_id":"$messageId","chatter_user_id":"42"}}}"""
    }
}
