package n7.bondcast.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receive
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck
import java.net.ServerSocket
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals

/** Настоящие сокеты и OkHttp: подпись сервер проверяет сам, чужим кодом (javax.crypto). */
class TelemetryHttpTest {

    private val api = TelemetryApiImpl(HttpClient(OkHttp) { telemetryDefaults() }, System::currentTimeMillis)

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun address(port: Int, password: String = "пароль") = TelemetryServer(TelemetryAddress("127.0.0.1", port), password)

    @Test
    fun `подпись сходится на живом сервере`() = runBlocking {
        val port = freePort()
        val received = StringBuilder()
        val server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                for (path in listOf("/v1/telemetry", "/v1/ping")) {
                    post(path) {
                        val body = call.receive<ByteArray>()
                        val header = { name: String -> call.request.headers["X-Bondcast-$name"].orEmpty() }
                        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec("пароль".toByteArray(), "HmacSHA256")) }
                        mac.update("v1\n${header("Session")}\n${header("Offset")}\n${header("Time")}\n".toByteArray())
                        val sign = mac.doFinal(body).joinToString("") { "%02x".format(it) }
                        when {
                            sign != header("Sign") -> call.respondText("", status = HttpStatusCode.Unauthorized)
                            path == "/v1/ping" -> call.respondText("""{"ok":true}""")
                            else -> {
                                received.append(body.decodeToString())
                                call.respondText("""{"size":${received.toString().toByteArray().size}}""")
                            }
                        }
                    }
                }
            }
        }.start(wait = false)
        try {
            assertEquals(TelemetryCheck.OK, api.ping(address(port)))
            assertEquals(TelemetryCheck.WRONG_PASSWORD, api.ping(address(port, "не тот")))
            val body = "{\"k\":\"e\",\"m\":\"связь\"}\n".toByteArray()
            assertEquals(SendResult.Received(body.size.toLong(), true), api.send(address(port), "20261219-abc", 0, body, 5_000))
            assertEquals("{\"k\":\"e\",\"m\":\"связь\"}\n", received.toString())
        } finally {
            server.stop(100, 500)
        }
    }

    @Test
    fun `порт закрыт — ответа нет`() = runBlocking {
        assertEquals(TelemetryCheck.NO_ANSWER, api.ping(address(freePort())))
    }
}
