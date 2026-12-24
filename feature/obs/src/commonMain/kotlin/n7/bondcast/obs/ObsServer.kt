package n7.bondcast.obs

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodedPath
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import n7.bondcast.settings.TelemetryAddress
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Что пульт просит у OBS. Не «переключи», а «пусть будет так»: повтор ничего не испортит. */
internal sealed interface ObsCommand {
    data object Look : ObsCommand
    data class Scene(val name: String) : ObsCommand
    data class Stream(val on: Boolean) : ObsCommand
    data class Record(val on: Boolean) : ObsCommand
}

internal sealed interface ObsReply {
    /** Ответил свой сервер: подпись сошлась. */
    data class Seen(val data: JsonObject) : ObsReply
    data object WrongPassword : ObsReply

    /** Сервер прежней версии: про пульт он ещё не знает. */
    data object OldServer : ObsReply
    data class Silent(val cause: String) : ObsReply
}

/** Пульт OBS на своём сервере: docs/telemetry.md, раздел «Пульт OBS». Не бросает, кроме отмены. */
internal fun interface ObsServer {
    suspend fun ask(address: TelemetryAddress, password: String, command: ObsCommand, ticket: String): ObsReply
}

internal class ObsServerImpl(
    private val http: HttpClient,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val nonce: () -> String = ::newNonce,
) : ObsServer {

    override suspend fun ask(address: TelemetryAddress, password: String, command: ObsCommand, ticket: String): ObsReply = try {
        val proof = ObsServerProof(password, nonce(), now())
        val body = proof.body(command, ticket)
        val response = http.post {
            url {
                protocol = URLProtocol.HTTP
                host = address.host.let { if (':' in it && '[' !in it) "[$it]" else it }
                port = address.port
                encodedPath = "/v1/obs"
            }
            proof.headers(body).forEach { (name, value) -> header(name, value) }
            setBody(ByteArrayContent(body, ContentType.Application.Json))
        }
        val text = response.bodyAsText()
        when (response.status.value) {
            200 -> if (proof.trusts(response.headers[ObsServerProof.SIGN], text)) ObsReply.Seen(parseObject(text)) else ObsReply.Silent("чужая подпись")
            401 -> ObsReply.WrongPassword
            404 -> ObsReply.OldServer
            else -> ObsReply.Silent("код ${response.status.value}")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ObsReply.Silent(e::class.simpleName.orEmpty())
    }
}

/** Сервер ждёт OBS до 9 с, прежде чем сказать, что тот завис. */
internal fun HttpClientConfig<*>.obsServerDefaults() {
    expectSuccess = false
    // ответ с переадресацией — это уже не наш сервер
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 11_000
        requestTimeoutMillis = 12_000
    }
}

@OptIn(ExperimentalUuidApi::class)
private fun newNonce(): String = Uuid.random().toHexString()
