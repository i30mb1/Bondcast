package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodedPath
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal class ServerTalkImpl(
    private val http: HttpClient,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val nonce: () -> String = ::newNonce,
) : ServerTalk {

    override suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply {
        val limitMs = question.limitMs ?: return send(server, question)
        return withTimeoutOrNull(limitMs) { send(server, question) } ?: ServerReply.Silent("не успел")
    }

    private suspend fun send(server: MemeServer, question: ServerQuestion): ServerReply = try {
        val nonce = nonce()
        val proof = MemeProof(server.password, nonce, now())
        http.preparePost {
            ask(server, question.path, proof, question.session, 0, question.body(nonce))
            timeout { socketTimeoutMillis = question.waitMs }
        }.execute { response -> if (response.status.value == 200) own(response, proof, question) else ServerReply.Refused(response.status.value) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ServerReply.Silent(e::class.simpleName.orEmpty())
    }

    private suspend fun own(response: HttpResponse, proof: MemeProof, question: ServerQuestion): ServerReply {
        // подпись ещё не проверена: ответить мог кто угодно и сколько угодно
        val bytes = response.bodyAsChannel().readBuffer(question.maxReply + 1).readByteArray()
        if (bytes.size > question.maxReply) return ServerReply.Silent("ответ слишком длинный")
        return if (proof.trusts(question.stamp, response.headers[MemeProof.SIGN], bytes)) ServerReply.Own(bytes) else ServerReply.Silent("чужая подпись")
    }
}

internal fun HttpRequestBuilder.ask(server: MemeServer, path: String, proof: MemeProof, session: String, offset: Long, body: ByteArray) {
    url {
        protocol = URLProtocol.HTTP
        host = server.address.host.let { if (':' in it && '[' !in it) "[$it]" else it }
        port = server.address.port
        encodedPath = path
    }
    proof.headers(session, offset, body).forEach { (name, value) -> header(name, value) }
    setBody(ByteArrayContent(body, ContentType.Application.Json))
}

/** Общего предела на запрос нет: файл по медленной сети идёт долго. Замолчавший сервер ловит socketTimeout. */
internal fun HttpClientConfig<*>.memesDefaults() {
    expectSuccess = false
    // ответ с переадресацией — это уже не наш сервер
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 15_000
    }
}

@OptIn(ExperimentalUuidApi::class)
internal fun newNonce(): String = Uuid.random().toHexString()
