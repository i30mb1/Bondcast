package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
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
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** @param unmetered сеть телефона безлимитная. */
internal class MemeApiImpl(
    private val http: HttpClient,
    private val unmetered: () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val nonce: () -> String = ::newNonce,
) : MemeApi {

    override suspend fun isFree(server: MemeServer): Boolean = unmetered()

    override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply = try {
        val nonce = nonce()
        val proof = MemeProof(server.password, nonce, now())
        val body = listBody(nonce, rewards, have).takeIf { it.size <= MAX_LIST_BODY } ?: listBody(nonce, null, have)
        http.preparePost { ask(server, "/v1/memes", proof, "memes-list", 0, body) }.execute { response ->
            when (response.status.value) {
                200 -> listOf(response, proof)
                401 -> ListReply.WrongPassword
                404 -> ListReply.OldServer
                else -> ListReply.Silent("код ${response.status.value}")
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ListReply.Silent(e::class.simpleName.orEmpty())
    }

    private suspend fun listOf(response: HttpResponse, proof: MemeProof): ListReply {
        // подпись ещё не проверена: ответить мог кто угодно и сколько угодно
        val bytes = response.bodyAsChannel().readBuffer(MAX_LIST_REPLY + 1).readByteArray()
        if (bytes.size > MAX_LIST_REPLY) return ListReply.Silent("список слишком длинный")
        val text = bytes.decodeToString()
        if (!proof.trusts(response.headers[MemeProof.SIGN], text)) return ListReply.Silent("чужая подпись")
        val json = Json.parseToJsonElement(text).jsonObject
        return when (val state = json["state"]?.jsonPrimitive?.content) {
            "ready" -> MemeListJson.read(json)?.let(ListReply::Known) ?: ListReply.Silent("непонятный список")
            "panel" -> ListReply.PanelOff
            else -> ListReply.Silent("состояние $state")
        }
    }

    override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply = try {
        val nonce = nonce()
        val body = buildJsonObject {
            put("nonce", nonce)
            put("sha256", file.sha256)
        }.toString().encodeToByteArray()
        http.preparePost { ask(server, "/v1/memes/file", MemeProof(server.password, nonce, now()), "memes-file", offset, body) }.execute { response ->
            when (response.status.value) {
                200 -> pour(response, file.size - offset, sink)
                401 -> FileReply.WRONG_PASSWORD
                410 -> FileReply.GONE
                416 -> FileReply.PAST_END
                429 -> FileReply.BUSY
                else -> FileReply.SILENT
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: StorageException) {
        throw e
    } catch (_: Exception) {
        FileReply.SILENT
    }

    private suspend fun pour(response: HttpResponse, expected: Long, sink: FileSink): FileReply {
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(BUFFER)
        var left = expected
        while (true) {
            val count = channel.readAvailable(buffer)
            if (count < 0) return FileReply.DONE
            left -= count
            if (left < 0) return FileReply.TOO_LONG
            if (count > 0) sink.write(buffer, count)
        }
    }

    private fun HttpRequestBuilder.ask(server: MemeServer, path: String, proof: MemeProof, session: String, offset: Long, body: ByteArray) {
        url {
            protocol = URLProtocol.HTTP
            host = server.address.host.let { if (':' in it && '[' !in it) "[$it]" else it }
            port = server.address.port
            encodedPath = path
        }
        proof.headers(session, offset, body).forEach { (name, value) -> header(name, value) }
        setBody(ByteArrayContent(body, ContentType.Application.Json))
    }

    private fun listBody(nonce: String, rewards: List<RewardInfo>?, have: Int): ByteArray = buildJsonObject {
        put("nonce", nonce)
        if (rewards == null) put("rewards", JsonNull) else putJsonArray("rewards") {
            rewards.forEach {
                addJsonObject {
                    put("id", it.id)
                    put("title", it.title)
                    put("cost", it.cost)
                    put("enabled", it.enabled)
                }
            }
        }
        put("have", have)
    }.toString().encodeToByteArray()

    private companion object {
        const val MAX_LIST_BODY = 64 * 1024

        /** Мем занимает в списке около 400 байт, наград на канале — десятки. */
        const val MAX_LIST_REPLY = 1024L * 1024
        const val BUFFER = 64 * 1024
    }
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
private fun newNonce(): String = Uuid.random().toHexString()
