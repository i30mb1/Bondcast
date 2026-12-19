package n7.bondcast.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class TelemetryApiImplTest {

    private val requests = ArrayList<HttpRequestData>()
    private val server = TelemetryServer(TelemetryAddress("10.0.0.2", 5000), "secret")
    private val body = "{}\n".encodeToByteArray()

    private fun api(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = TelemetryApiImpl(
        HttpClient(
            MockEngine {
                requests += it
                handler(it)
            },
        ) { telemetryDefaults() },
        now = { 1797680101123 },
    )

    private suspend fun answer(status: Int, text: String = "") =
        api { respond(text, HttpStatusCode.fromValue(status)) }.send(server, "20261219-abc", 7, body, 1_000)

    @Test
    fun `запрос ровно такой как в описании`() = runTest {
        answer(200, """{"size":10}""")

        val request = requests.single()
        assertEquals("http://10.0.0.2:5000/v1/telemetry", request.url.toString())
        assertEquals("POST", request.method.value)
        assertEquals("20261219-abc", request.headers["X-Bondcast-Session"])
        assertEquals("7", request.headers["X-Bondcast-Offset"])
        assertEquals("1797680101123", request.headers["X-Bondcast-Time"])
        assertEquals(telemetrySign("secret", "20261219-abc", 7, 1797680101123, body), request.headers["X-Bondcast-Sign"])
        assertContentEquals(body, request.body.toByteArray())
    }

    @Test
    fun `ответы сервера`() = runTest {
        assertEquals(SendResult.Received(10, matched = true), answer(200, """{"size":10}"""))
        assertEquals(SendResult.Received(3, matched = false), answer(409, """{"size":3}"""))
        assertEquals(SendResult.WrongPassword, answer(401))
        assertEquals(SendResult.Refused, answer(400))
        assertEquals(SendResult.Refused, answer(413))
        for (code in listOf(429, 500, 502, 507, 404, 302)) assertEquals(SendResult.Failed, answer(code), "$code")
        // по адресу отвечает чужая страница
        assertEquals(SendResult.Failed, answer(200, "<html>"))
        assertEquals(SendResult.Failed, answer(200, """{"size":-1}"""))
    }

    @Test
    fun `обрыв связи — не исключение`() = runTest {
        assertEquals(SendResult.Failed, api { throw IOException("обрыв") }.send(server, "20261219-abc", 0, body, 1_000))
    }

    @Test
    fun `проверка различает пароль порт и чужой сервер`() = runTest {
        assertEquals(TelemetryCheck.OK, api { respond("""{"ok":true}""") }.ping(server))
        assertEquals("http://10.0.0.2:5000/v1/ping", requests.last().url.toString())
        assertEquals("ping-check", requests.last().headers["X-Bondcast-Session"])
        assertEquals(TelemetryCheck.WRONG_PASSWORD, api { respond("", HttpStatusCode.Unauthorized) }.ping(server))
        assertEquals(TelemetryCheck.UNEXPECTED, api { respond("<html>") }.ping(server))
        assertEquals(TelemetryCheck.UNEXPECTED, api { respond("", HttpStatusCode.NotFound) }.ping(server))
        assertEquals(TelemetryCheck.NO_ANSWER, api { throw IOException("порт закрыт") }.ping(server))
    }

    @Test
    fun `адрес IPv6 попадает в скобки`() = runTest {
        api { respond("") }.ping(TelemetryServer(TelemetryAddress("fd00::5", 5001), "secret"))
        assertEquals("http://[fd00::5]:5001/v1/ping", requests.single().url.toString())
    }
}
