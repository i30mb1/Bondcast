package n7.bondcast.chat.twitch

import io.ktor.http.HttpMethod
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal sealed interface VoteReply<out T> {
    data class Done<T>(val value: T) : VoteReply<T>
    data class Refused(val why: VoteTrouble) : VoteReply<Nothing>

    /** Дошла ли просьба, неизвестно. */
    data class Failed(val cause: String) : VoteReply<Nothing>
}

/** Прогнозы в Helix: https://dev.twitch.tv/docs/api/reference/predictions. */
internal class VotingApi(private val helix: HelixAsk) {

    /** Последнее голосование канала, даже законченное; null — их не было. */
    suspend fun last(): VoteReply<TwitchVote?> =
        ask(HttpMethod.Get, listOf("first" to "1")) { json -> json.array("data").objects().firstOrNull()?.let(::vote) }

    suspend fun open(title: String, options: List<String>, seconds: Int): VoteReply<TwitchVote> = ask(
        HttpMethod.Post,
        body = { channelId ->
            buildJsonObject {
                put("broadcaster_id", channelId)
                put("title", title)
                putJsonArray("outcomes") { options.forEach { addJsonObject { put("title", it) } } }
                put("prediction_window", seconds)
            }
        },
        parse = ::single,
    )

    suspend fun end(id: String, status: VoteStatus, winnerId: String? = null): VoteReply<TwitchVote> = ask(
        HttpMethod.Patch,
        body = { channelId ->
            buildJsonObject {
                put("broadcaster_id", channelId)
                put("id", id)
                put("status", status.name)
                if (winnerId != null) put("winning_outcome_id", winnerId)
            }
        },
        parse = ::single,
    )

    private suspend fun <T> ask(
        method: HttpMethod,
        query: List<Pair<String, String>> = emptyList(),
        body: ((String) -> JsonObject)? = null,
        parse: (JsonObject) -> T,
    ): VoteReply<T> = when (val reply = withTimeoutOrNull(TIMEOUT_MS) { helix.ask(method, "predictions", query, body, parse) }) {
        null -> VoteReply.Failed("нет ответа")
        is HelixReply.Done -> VoteReply.Done(reply.value)
        is HelixReply.Refused -> VoteReply.Refused(trouble(reply.code, reply.message))
        is HelixReply.Failed -> VoteReply.Failed(reply.cause)
        HelixReply.NoLogin -> VoteReply.Refused(VoteTrouble.LOGIN)
    }

    /** Отдельных кодов у отказов нет, только слова. */
    private fun trouble(code: Int, message: String): VoteTrouble {
        val words = message.replace('_', ' ')
        return when {
            code == 401 -> VoteTrouble.LOGIN
            code == 404 -> VoteTrouble.GONE
            "partner" in words || "affiliate" in words || "points enabled" in words -> VoteTrouble.NO_POINTS
            "automod" in words || "moderation" in words -> VoteTrouble.REJECTED
            "already" in words -> VoteTrouble.BUSY
            else -> VoteTrouble.BAD
        }
    }

    private fun single(json: JsonObject): TwitchVote = vote(json.array("data").objects().single())

    companion object {
        private const val TIMEOUT_MS = 15_000L

        fun vote(json: JsonObject): TwitchVote {
            val startedAtMs = requireNotNull(json.optTimeMs("created_at")) { "нет created_at" }
            return TwitchVote(
                id = json.string("id"),
                title = json.optString("title"),
                options = options(json),
                status = json.string("status").let { if (it == "ACTIVE") VoteStatus.OPEN else VoteStatus.valueOf(it) },
                startedAtMs = startedAtMs,
                endsAtMs = startedAtMs + json.optInt("prediction_window", 0) * 1000L,
                winnerId = json.optString("winning_outcome_id").ifBlank { null },
            )
        }

        /** Голосование из события; в законченном нет времени приёма, но оно тогда и не нужно. */
        fun vote(json: JsonObject, status: VoteStatus): TwitchVote {
            val startedAtMs = requireNotNull(json.optTimeMs("started_at")) { "нет started_at" }
            return TwitchVote(
                id = json.string("id"),
                title = json.optString("title"),
                options = options(json),
                status = status,
                startedAtMs = startedAtMs,
                endsAtMs = json.optTimeMs("locks_at") ?: json.optTimeMs("locked_at") ?: startedAtMs,
                winnerId = json.optString("winning_outcome_id").ifBlank { null },
            )
        }

        private fun options(json: JsonObject) = json.array("outcomes").objects().map {
            VoteOption(it.string("id"), it.optString("title"), it.optLong("channel_points", 0))
        }
    }
}
