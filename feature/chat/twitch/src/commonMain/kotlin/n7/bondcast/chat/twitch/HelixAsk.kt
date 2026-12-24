package n7.bondcast.chat.twitch

import io.ktor.http.HttpMethod
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/** Ответ Helix; что значит отказ, решает тот, кто спрашивал. */
internal sealed interface HelixReply<out T> {
    data class Done<T>(val value: T) : HelixReply<T>

    /** @param message слова Twitch строчными буквами. */
    data class Refused(val code: Int, val message: String) : HelixReply<Nothing>

    /** Не вошли или вошли без нужного права. */
    data object NoLogin : HelixReply<Nothing>

    /** Дошла ли просьба, неизвестно. */
    data class Failed(val cause: String) : HelixReply<Nothing>
}

/** Просьбы к Helix о своём канале с правом [scope]. Не бросает, кроме отмены. */
internal class HelixAsk(private val session: TwitchSession, private val api: TwitchApi, private val scope: String) {

    /** @param body тело по id канала: одни просьбы ждут его в строке запроса, другие — в теле. */
    suspend fun <T> ask(
        method: HttpMethod,
        path: String,
        query: List<Pair<String, String>>,
        body: ((channelId: String) -> JsonObject)? = null,
        parse: (JsonObject) -> T,
    ): HelixReply<T> {
        try {
            val userId = session.userId
            if (userId == null || session.authState.value.accessTo(scope) != TwitchAccess.READY) return HelixReply.NoLogin
            val token = session.accessToken() ?: return noToken()
            val all = listOf("broadcaster_id" to userId) + query
            val json = body?.invoke(userId)
            var (code, text) = api.helix(method, path, token, all, json)
            if (code == 401) {
                val fresh = session.accessTokenInsteadOf(token) ?: return noToken()
                api.helix(method, path, fresh, all, json).let { (again, reply) ->
                    code = again
                    text = reply
                }
            }
            if (code in 200..299) return HelixReply.Done(parse(if (text.isBlank()) JsonObject(emptyMap()) else parseObject(text)))
            if (code !in REFUSALS) return HelixReply.Failed("код $code")
            return HelixReply.Refused(code, runCatching { parseObject(text).optString("message") }.getOrDefault("").lowercase())
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return HelixReply.Failed(e.toString())
        }
    }

    /** Обновить токен не вышло: либо Twitch закрыл вход, либо просто нет сети. */
    private fun noToken(): HelixReply<Nothing> =
        if (session.userId == null) HelixReply.NoLogin else HelixReply.Failed("токен Twitch не обновился")

    private companion object {
        val REFUSALS = setOf(400, 401, 403, 404)
    }
}

/** Есть ли у входа право [scope]. У входа из прежних версий новых прав нет. */
internal fun TwitchAuthState.accessTo(scope: String): TwitchAccess = when {
    this !is TwitchAuthState.LoggedIn -> TwitchAccess.LOGGED_OUT
    scope in scopes -> TwitchAccess.READY
    else -> TwitchAccess.NEEDS_LOGIN
}
