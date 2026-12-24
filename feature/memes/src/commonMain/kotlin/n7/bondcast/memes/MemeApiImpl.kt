package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.request.preparePost
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Clock

/** @param unmetered сеть телефона безлимитная. */
internal class MemeApiImpl(
    private val http: HttpClient,
    private val unmetered: suspend () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val nonce: () -> String = ::newNonce,
) : MemeApi {

    override suspend fun isFree(server: MemeServer): Boolean = unmetered()

    private val talk = ServerTalkImpl(http, now, nonce)

    override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
        val question = ServerQuestion("/v1/memes", "memes-list", "v1-memes", MAX_LIST_REPLY) { nonce ->
            listBody(nonce, rewards, have).takeIf { it.size <= MAX_LIST_BODY } ?: listBody(nonce, null, have)
        }
        return when (val reply = talk.ask(server, question)) {
            is ServerReply.Own -> runCatching { listOf(reply.text) }.getOrElse { ListReply.Silent("непонятный список") }
            is ServerReply.Refused -> when (reply.code) {
                401 -> ListReply.WrongPassword
                404 -> ListReply.OldServer
                else -> ListReply.Silent("код ${reply.code}")
            }
            is ServerReply.Silent -> ListReply.Silent(reply.cause)
        }
    }

    private fun listOf(text: String): ListReply {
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
