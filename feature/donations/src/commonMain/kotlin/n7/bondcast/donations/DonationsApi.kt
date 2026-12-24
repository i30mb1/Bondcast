package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Ключ больше не годится. */
internal class LoginLost : Exception("DonationAlerts не принял ключ")

/** Просили слишком часто: предел один на всех, кто пользуется Bondcast. */
internal class TooOften : IOException("DonationAlerts просит подождать")

/** @param socketToken с ним открывается соединение. */
internal data class DonationsUser(val id: String, val socketToken: String)

/** Запросы к DonationAlerts: https://www.donationalerts.com/apidoc. */
internal class DonationsApi(private val http: HttpClient, private val root: String = "https://www.donationalerts.com/api/v1") {

    suspend fun user(token: String): DonationsUser {
        val data = ask(token, HttpMethod.Get, "/user/oauth").child("data") ?: throw IOException("нет данных о стримере")
        return DonationsUser(
            id = data.text("id") ?: throw IOException("нет номера стримера"),
            socketToken = data.text("socket_connection_token") ?: throw IOException("нет ключа соединения"),
        )
    }

    /** Пропуск на канал донатов для этого соединения. */
    suspend fun channelToken(token: String, channel: String, clientId: String): String {
        val body = buildJsonObject {
            putJsonArray("channels") { add(JsonPrimitive(channel)) }
            put("client", clientId)
        }
        val given = ask(token, HttpMethod.Post, "/centrifuge/subscribe") { setBody(TextContent(body.toString(), ContentType.Application.Json)) }
        return given.list("channels").filterIsInstance<JsonObject>().firstOrNull { it.text("channel") == channel }?.text("token")
            ?: throw IOException("канал донатов не дали")
    }

    /** История, новые первыми. */
    suspend fun donations(token: String, page: Int): List<Donation> =
        ask(token, HttpMethod.Get, "/alerts/donations") { url.parameters.append("page", "$page") }
            .list("data").filterIsInstance<JsonObject>().mapNotNull { DonationJson.donation(it, isLate = true) }

    private suspend fun ask(token: String, how: HttpMethod, path: String, more: HttpRequestBuilder.() -> Unit = {}): JsonObject = withTimeout(TIMEOUT_MS) {
        val response = http.request(root + path) {
            method = how
            header("Authorization", "Bearer $token")
            more()
        }
        when (val code = response.status.value) {
            in 200..299 -> DonationJson.read(response.bodyAsText()) ?: throw IOException("непонятный ответ на $path")
            401 -> throw LoginLost()
            429 -> throw TooOften()
            else -> throw IOException("$path: $code")
        }
    }

    internal companion object {
        const val SOCKET = "wss://centrifugo.donationalerts.com/connection/websocket"
        private const val TIMEOUT_MS = 15_000L
    }
}
