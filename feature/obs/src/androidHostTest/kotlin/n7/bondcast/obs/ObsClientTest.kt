package n7.bondcast.obs

import io.ktor.client.HttpClient
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.application.install
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/**
 * ObsClient против живого WebSocket-сервера, который отвечает как obs-websocket v5:
 * Hello с challenge → проверка токена → Identified → ответы на запросы.
 */
class ObsClientTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient { install(ClientWebSockets) }
    private var server: EmbeddedServer<*, *>? = null

    @AfterTest
    fun tearDown() {
        scope.cancel()
        http.close()
        server?.stop(0, 0)
    }

    private fun startFakeObs(password: String, failRequests: Boolean = false): Int {
        val engine = embeddedServer(CIO, port = 0) {
            install(ServerWebSockets)
            routing {
                webSocket("/") {
                    send(Frame.Text("""{"op":0,"d":{"rpcVersion":1,"authentication":{"salt":"c2FsdA==","challenge":"Y2hhbGxlbmdl"}}}"""))
                    val identify = parseObject((incoming.receive() as Frame.Text).readText())
                    val token = identify.obj("d").optString("authentication")
                    if (token != obsAuthToken(password, "c2FsdA==", "Y2hhbGxlbmdl")) {
                        close(CloseReason(CLOSE_AUTH_FAILED.toShort(), "Authentication failed."))
                        return@webSocket
                    }
                    send(Frame.Text("""{"op":2,"d":{"negotiatedRpcVersion":1}}"""))
                    send(Frame.Text("""{"op":5,"d":{"eventType":"CurrentProgramSceneChanged","eventData":{"sceneName":"Game"}}}"""))
                    for (frame in incoming) {
                        val d = parseObject((frame as Frame.Text).readText()).obj("d")
                        val id = d.string("requestId")
                        val type = d.string("requestType")
                        val reply = if (failRequests) {
                            """{"op":7,"d":{"requestId":"$id","requestType":"$type","requestStatus":{"result":false,"code":500,"comment":"no"}}}"""
                        } else {
                            val scene = d.optObj("requestData")?.optString("sceneName") ?: ""
                            """{"op":7,"d":{"requestId":"$id","requestType":"$type","requestStatus":{"result":true,"code":100},"responseData":{"echo":"$scene"}}}"""
                        }
                        send(Frame.Text(reply))
                    }
                }
            }
        }.start(wait = false)
        server = engine
        return runBlocking { engine.engine.resolvedConnectors().first().port }
    }

    @Test
    fun `рукопожатие с паролем и запрос с ответом`(): Unit = runBlocking {
        val port = startFakeObs(password = "supersecret")
        val client = ObsClient(http, scope, "127.0.0.1", port, "supersecret")
        withTimeout(10_000) {
            client.connect()
            val response = client.request("SetCurrentProgramScene", buildJsonObject { put("sceneName", "Game") })
            assertEquals("Game", response.string("echo"))
        }
        client.close()
        assertEquals(null, client.closed.await())
    }

    @Test
    fun `адрес молчит и это ошибка а не отмена`(): Unit = runBlocking {
        // роутер не пускает на внешний адрес: соединение висит. Отмену пульт принял бы за закрытую панель и больше не пробовал
        ServerSocket(0).use { silent ->
            val client = ObsClient(http, scope, "127.0.0.1", silent.localPort, "p")
            val error = assertFails { client.connect() }
            assertFalse(error is CancellationException, "$error")
        }
    }

    @Test
    fun `события приходят после Identified`(): Unit = runBlocking {
        val port = startFakeObs(password = "p")
        val client = ObsClient(http, scope, "127.0.0.1", port, "p")
        val event = scope.async { client.events.first() }
        withTimeout(10_000) {
            client.connect()
            val (type, data) = event.await()
            assertEquals("CurrentProgramSceneChanged", type)
            assertEquals("Game", data.string("sceneName"))
        }
        client.close()
    }

    @Test
    fun `неверный пароль — ObsAuthException через closed`(): Unit = runBlocking {
        val port = startFakeObs(password = "right")
        val client = ObsClient(http, scope, "127.0.0.1", port, "wrong")
        withTimeout(10_000) {
            runCatching { client.connect() }
            assertIs<ObsAuthException>(client.closed.await())
        }
    }

    @Test
    fun `отказ OBS на запрос — ObsRequestException с кодом`(): Unit = runBlocking {
        val port = startFakeObs(password = "p", failRequests = true)
        val client = ObsClient(http, scope, "127.0.0.1", port, "p")
        withTimeout(10_000) {
            client.connect()
            val error = assertFailsWith<ObsRequestException> { client.request("StartStream") }
            assertEquals(500, error.code)
        }
        client.close()
    }
}
