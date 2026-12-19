package n7.bondcast.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodedPath
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import n7.bondcast.settings.TelemetryCheck

internal class TelemetryApiImpl(
    private val http: HttpClient,
    private val now: () -> Long,
) : TelemetryApi {

    override suspend fun send(
        server: TelemetryServer,
        session: String,
        offset: Long,
        body: ByteArray,
        timeoutMs: Long,
    ): SendResult {
        val (code, text) = request(server, "/v1/telemetry", session, offset, body, timeoutMs) ?: return SendResult.Failed
        return when (code) {
            200, 409 -> size(text)?.let { SendResult.Received(it, matched = code == 200) } ?: SendResult.Failed
            401 -> SendResult.WrongPassword
            400, 413 -> SendResult.Refused
            else -> SendResult.Failed
        }
    }

    override suspend fun ping(server: TelemetryServer): TelemetryCheck {
        val (code, text) = request(server, "/v1/ping", PING_SESSION, 0, ByteArray(0), PING_TIMEOUT_MS)
            ?: return TelemetryCheck.NO_ANSWER
        return when {
            code == 200 && "\"ok\"" in text -> TelemetryCheck.OK
            code == 401 -> TelemetryCheck.WRONG_PASSWORD
            else -> TelemetryCheck.UNEXPECTED
        }
    }

    /** Код и тело ответа; null — ответа нет. */
    private suspend fun request(
        server: TelemetryServer,
        path: String,
        session: String,
        offset: Long,
        body: ByteArray,
        timeoutMs: Long,
    ): Pair<Int, String>? = try {
        val time = now()
        val response = http.post {
            url {
                protocol = URLProtocol.HTTP
                host = server.address.host.let { if (':' in it && '[' !in it) "[$it]" else it }
                port = server.address.port
                encodedPath = path
            }
            header("X-Bondcast-Session", session)
            header("X-Bondcast-Offset", offset.toString())
            header("X-Bondcast-Time", time.toString())
            header("X-Bondcast-Sign", telemetrySign(server.password, session, offset, time, body))
            setBody(ByteArrayContent(body, ContentType("application", "x-ndjson")))
            timeout { requestTimeoutMillis = timeoutMs }
        }
        response.status.value to response.bodyAsText()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun size(text: String): Long? = runCatching {
        Json.parseToJsonElement(text).jsonObject["size"]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 }
    }.getOrNull()

    private companion object {
        const val PING_SESSION = "ping-check"
        const val PING_TIMEOUT_MS = 8_000L
    }
}

/** Настройки клиента, общие для OkHttp и Darwin. */
internal fun HttpClientConfig<*>.telemetryDefaults() {
    expectSuccess = false
    // ответ с переадресацией — это уже не наш сервер
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 8_000
    }
}
