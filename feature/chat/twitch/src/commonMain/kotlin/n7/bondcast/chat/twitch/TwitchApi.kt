package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.parameters
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Разовые HTTP-вызовы Twitch: DCF-логин (id.twitch.tv) и Helix (api.twitch.tv). */
internal class TwitchApi(
    private val http: HttpClient,
    private val clientId: String,
) {

    suspend fun requestDeviceCode(scopes: List<String>): DeviceCode {
        val (code, text) = http.submitForm(
            ID_DEVICE,
            parameters {
                append("client_id", clientId)
                append("scopes", scopes.joinToString(" "))
            },
        ).codeAndText()
        if (code !in 200..299) throw IOException("device code: $code $text")
        val json = parseObject(text)
        return DeviceCode(
            deviceCode = json.string("device_code"),
            userCode = json.string("user_code"),
            verificationUri = json.string("verification_uri"),
            expiresInSec = json.int("expires_in"),
            intervalSec = json.optInt("interval", DEFAULT_INTERVAL),
        )
    }

    suspend fun pollToken(deviceCode: String, scopes: List<String>): TokenResult = parseTokenResponse(
        http.submitForm(
            ID_TOKEN,
            parameters {
                append("client_id", clientId)
                append("scopes", scopes.joinToString(" "))
                append("device_code", deviceCode)
                append("grant_type", GRANT_DEVICE_CODE)
            },
        ).codeAndText(),
    )

    suspend fun refresh(refreshToken: String): TokenResult = parseTokenResponse(
        http.submitForm(
            ID_TOKEN,
            parameters {
                append("client_id", clientId)
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
            },
        ).codeAndText(),
    )

    suspend fun validate(accessToken: String): ValidateResult? {
        val (code, text) = http.get(ID_VALIDATE) { header("Authorization", "OAuth $accessToken") }.codeAndText()
        if (code != 200) return null
        val json = parseObject(text)
        return ValidateResult(
            userId = json.string("user_id"),
            login = json.string("login"),
            scopes = json.optArray("scopes")?.strings() ?: emptySet(),
            expiresInSec = json.optLong("expires_in", 0),
        )
    }

    /** Отзыв токена. false — Twitch его уже не знает. */
    suspend fun revoke(accessToken: String): Boolean = http.submitForm(
        ID_REVOKE,
        parameters {
            append("client_id", clientId)
            append("token", accessToken)
        },
    ).status.value == 200

    /** Ключ трансляции канала (helix/streams/key) — нужен скоуп channel:read:stream_key. */
    suspend fun getStreamKey(accessToken: String, broadcasterId: String): String? {
        val (code, text) = helixGet(HELIX_STREAM_KEY, accessToken) { parameter("broadcaster_id", broadcasterId) }
        if (code != 200) return null
        val data = parseObject(text).optArray("data") ?: return null
        if (data.isEmpty()) return null
        return data.objects().first().optString("stream_key").ifBlank { null }
    }

    /** id+login пользователя. login == null — сам залогиненный пользователь. null — такого нет, а сбой Twitch — исключение. */
    suspend fun getUser(accessToken: String, login: String?): Pair<String, String>? {
        val (code, text) = helixGet(HELIX_USERS, accessToken) {
            if (!login.isNullOrBlank()) parameter("login", login)
        }
        // 400 — такого имени и быть не может: пробел, кириллица
        if (code == 400) return null
        if (code != 200) throw IOException("Twitch не назвал канал: $code")
        val data = parseObject(text).optArray("data") ?: return null
        if (data.isEmpty()) return null
        val user = data.objects().first()
        return user.string("id") to user.string("login")
    }

    /** Создаёт EventSub-подписку на текущую WebSocket-сессию; возвращает код ответа — по нему решают, повторять ли. */
    suspend fun createEventSubSubscription(
        accessToken: String,
        type: String,
        version: String,
        condition: JsonObject,
        sessionId: String,
    ): Int {
        val payload = buildJsonObject {
            put("type", type)
            put("version", version)
            put("condition", condition)
            put(
                "transport",
                buildJsonObject {
                    put("method", "websocket")
                    put("session_id", sessionId)
                },
            )
        }
        val response = http.post(HELIX_EVENTSUB) {
            helixHeaders(accessToken)
            setBody(TextContent(payload.toString(), ContentType.Application.Json))
        }
        return response.status.value
    }

    /** Награды канала за баллы. null — их у канала нет вовсе: баллы доступны только партнёрам и компаньонам. */
    suspend fun getRewards(accessToken: String, broadcasterId: String): List<TwitchReward>? {
        val (code, text) = helixGet(HELIX_REWARDS, accessToken) { parameter("broadcaster_id", broadcasterId) }
        if (code == 403) return null
        if (code != 200) throw IOException("Twitch не отдал награды: $code")
        return parseObject(text).optArray("data")?.objects().orEmpty().map { reward ->
            TwitchReward(
                id = reward.string("id"),
                title = reward.optString("title"),
                cost = reward.optInt("cost", 0),
                enabled = reward.optString("is_enabled") == "true",
            )
        }
    }

    /** Значки чата (set_id/version → url картинки): глобальные + канала. */
    suspend fun getGlobalBadges(accessToken: String): Map<String, String> {
        val (code, text) = helixGet(HELIX_BADGES_GLOBAL, accessToken)
        return if (code == 200) parseBadges(text) else emptyMap()
    }

    suspend fun getChannelBadges(accessToken: String, broadcasterId: String): Map<String, String> {
        val (code, text) = helixGet(HELIX_BADGES, accessToken) { parameter("broadcaster_id", broadcasterId) }
        return if (code == 200) parseBadges(text) else emptyMap()
    }

    /** Кто сейчас в чате канала: страница по 100 + курсор пагинации. */
    suspend fun getChatters(
        accessToken: String,
        broadcasterId: String,
        moderatorId: String,
        cursor: String?,
    ): ChattersPage {
        val (code, text) = helixGet(HELIX_CHATTERS, accessToken) {
            parameter("broadcaster_id", broadcasterId)
            parameter("moderator_id", moderatorId)
            parameter("first", 100)
            if (!cursor.isNullOrBlank()) parameter("after", cursor)
        }
        if (code != 200) return ChattersPage(0, emptyList(), null)
        val json = parseObject(text)
        val names = json.optArray("data")?.objects()?.map { it.string("user_name") }.orEmpty()
        val nextCursor = json.optObj("pagination")?.optString("cursor")?.ifBlank { null }
        return ChattersPage(total = json.optInt("total", names.size), logins = names, cursor = nextCursor)
    }

    private fun parseBadges(text: String): Map<String, String> {
        val data = parseObject(text).optArray("data") ?: return emptyMap()
        val map = HashMap<String, String>()
        for (set in data.objects()) {
            val setId = set.string("set_id")
            val versions = set.optArray("versions") ?: continue
            for (version in versions.objects()) {
                val url = version.optString("image_url_2x").ifBlank { version.optString("image_url_1x") }
                if (url.isNotBlank()) map["$setId/${version.string("id")}"] = url
            }
        }
        return map
    }

    private suspend fun helixGet(
        url: String,
        accessToken: String,
        block: HttpRequestBuilder.() -> Unit = {},
    ): Pair<Int, String> = http.get(url) {
        helixHeaders(accessToken)
        block()
    }.codeAndText()

    private fun HttpRequestBuilder.helixHeaders(accessToken: String) {
        header("Authorization", "Bearer $accessToken")
        header("Client-Id", clientId)
    }

    private fun parseTokenResponse(response: Pair<Int, String>): TokenResult {
        val (code, text) = response
        val json = runCatching { parseObject(text) }.getOrNull()
        if (code in 200..299 && json != null) {
            return TokenResult.Success(
                access = json.string("access_token"),
                refresh = json.string("refresh_token"),
                expiresInSec = json.optLong("expires_in", DEFAULT_EXPIRES),
                scopes = json.optArray("scope")?.strings() ?: emptySet(),
            )
        }
        // сбой самого Twitch или чужая страница вместо ответа — это не отказ: из-за него нельзя выходить из аккаунта
        if (json == null || code >= 500 || code == 429) throw IOException("Twitch не ответил про токен: $code")
        val message = json.optString("message")
        return if (message.contains("authorization_pending")) TokenResult.Pending else TokenResult.Failed(message.ifBlank { "error $code" })
    }

    private suspend fun HttpResponse.codeAndText(): Pair<Int, String> = status.value to bodyAsText()

    private companion object {
        const val ID_DEVICE = "https://id.twitch.tv/oauth2/device"
        const val ID_TOKEN = "https://id.twitch.tv/oauth2/token"
        const val ID_REVOKE = "https://id.twitch.tv/oauth2/revoke"
        const val ID_VALIDATE = "https://id.twitch.tv/oauth2/validate"
        const val HELIX_USERS = "https://api.twitch.tv/helix/users"
        const val HELIX_STREAM_KEY = "https://api.twitch.tv/helix/streams/key"
        const val HELIX_EVENTSUB = "https://api.twitch.tv/helix/eventsub/subscriptions"
        const val HELIX_REWARDS = "https://api.twitch.tv/helix/channel_points/custom_rewards"
        const val HELIX_BADGES = "https://api.twitch.tv/helix/chat/badges"
        const val HELIX_BADGES_GLOBAL = "https://api.twitch.tv/helix/chat/badges/global"
        const val HELIX_CHATTERS = "https://api.twitch.tv/helix/chat/chatters"
        const val GRANT_DEVICE_CODE = "urn:ietf:params:oauth:grant-type:device_code"
        const val DEFAULT_INTERVAL = 5
        const val DEFAULT_EXPIRES = 14400L
    }
}

internal data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

internal data class ChattersPage(
    val total: Int,
    val logins: List<String>,
    val cursor: String?,
)

internal data class ValidateResult(
    val userId: String,
    val login: String,
    val scopes: Set<String>,
    val expiresInSec: Long,
)

internal sealed interface TokenResult {
    data class Success(
        val access: String,
        val refresh: String,
        val expiresInSec: Long,
        val scopes: Set<String>,
    ) : TokenResult

    data object Pending : TokenResult
    data class Failed(val message: String) : TokenResult
}
