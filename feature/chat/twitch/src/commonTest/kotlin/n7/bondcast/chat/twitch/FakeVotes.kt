package n7.bondcast.chat.twitch

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Прогнозы у поддельного Twitch: отказы — словами из его описания. */
internal class FakeVotes {

    data class Vote(
        val id: String,
        val title: String,
        val options: List<String>,
        val startedAt: Instant,
        val window: Int = 120,
        val status: String = "ACTIVE",
        val winner: String? = null,
        val points: List<Long> = options.map { 0L },
    ) {
        val isLive get() = status == "ACTIVE" || status == "LOCKED"
    }

    /** Новые первыми. */
    val all = MutableStateFlow<List<Vote>>(emptyList())
    val bodies = MutableStateFlow<List<String>>(emptyList())

    /** Держит ответ на просьбу: до дела она уже дошла. */
    val answerAllowed = MutableStateFlow(true)

    /** Сделать, но ответить этим. */
    @Volatile
    var answerWith: HttpStatusCode? = null

    /** Отказать этими словами. */
    @Volatile
    var refusal: Pair<HttpStatusCode, String>? = null

    fun add(id: String, title: String = "Дойду?", status: String = "ACTIVE", startedAt: Instant = Clock.System.now(), window: Int = 120) =
        Vote(id, title, listOf("Да", "Нет"), startedAt, window, status).also { made -> all.update { listOf(made) + it } }

    fun change(id: String, block: Vote.() -> Vote) = all.update { list -> list.map { if (it.id == id) it.block() else it } }

    fun install(routing: Routing) = with(routing) {
        get(PATH) { call.serve { HttpStatusCode.OK to data(all.value.take(1)) } }
        post(PATH) {
            call.serve { body ->
                val json = parseObject(body)
                when {
                    all.value.any { it.isLive } -> no("The broadcaster already has a prediction that's running; you may not create another prediction until the current prediction is resolved or canceled.")
                    else -> {
                        val options = json.array("outcomes").objects().map { it.string("title") }
                        val made = Vote("new-${all.value.size}", json.string("title"), options, Clock.System.now(), json.int("prediction_window"))
                        all.update { listOf(made) + it }
                        HttpStatusCode.OK to data(listOf(made))
                    }
                }
            }
        }
        patch(PATH) {
            call.serve { body ->
                val json = parseObject(body)
                val status = json.string("status")
                val old = all.value.firstOrNull { it.id == json.string("id") }
                when {
                    old == null -> HttpStatusCode.NotFound to """{"message":"The prediction in the id field was not found."}"""
                    !old.isLive || status == "LOCKED" && old.status != "ACTIVE" -> no("To update the prediction's status to $status, its current status must be ACTIVE")
                    else -> {
                        change(old.id) { copy(status = status, winner = json.optString("winning_outcome_id").ifBlank { null }) }
                        HttpStatusCode.OK to data(all.value.filter { it.id == old.id })
                    }
                }
            }
        }
    }

    private fun no(message: String) = HttpStatusCode.BadRequest to """{"error":"Bad Request","status":400,"message":"$message"}"""

    private suspend fun ApplicationCall.serve(block: (body: String) -> Pair<HttpStatusCode, String>) {
        val body = receiveText()
        if (body.isNotEmpty()) bodies.update { it + body }
        val refused = refusal?.takeIf { body.isNotEmpty() }?.let { (code, message) -> code to """{"message":"$message"}""" }
        var (code, text) = refused ?: block(body)
        if (body.isNotEmpty()) {
            answerAllowed.first { it }
            answerWith?.let {
                code = it
                text = "<html>"
            }
        }
        respondText(text, ContentType.Application.Json, code)
    }

    private fun data(votes: List<Vote>) = """{"data":[${votes.joinToString { json(it) }}],"pagination":{}}"""

    private fun json(vote: Vote): String = with(vote) {
        val times = if (isLive) """"ended_at":null""" else """"ended_at":"$startedAt""""
        """{"id":"$id","broadcaster_id":"1","title":"$title","winning_outcome_id":${winner?.let { "\"$it\"" }},"outcomes":[${outcomes(vote)}],""" +
            """"prediction_window":$window,"status":"$status","created_at":"$startedAt",$times,"locked_at":null}"""
    }

    companion object {
        private const val PATH = "/helix/predictions"

        private fun outcomes(vote: Vote) = vote.options.withIndex().joinToString { (i, title) ->
            """{"id":"o$i","title":"$title","users":1,"channel_points":${vote.points[i]},"top_predictors":null,"color":"BLUE"}"""
        }

        /** Событие; поля — из примеров Twitch. */
        fun event(kind: String, vote: Vote): String {
            val time = when (kind) {
                "lock" -> """"locked_at":"${vote.startedAt + vote.window.seconds}""""
                "end" -> """"ended_at":"${vote.startedAt + vote.window.seconds}","status":"${vote.status.lowercase()}","winning_outcome_id":"${vote.winner.orEmpty()}""""
                else -> """"locks_at":"${vote.startedAt + vote.window.seconds}""""
            }
            return FakeTwitch.event("channel.prediction.$kind", """"id":"${vote.id}","title":"${vote.title}","outcomes":[${outcomes(vote)}],"started_at":"${vote.startedAt}",$time""")
        }
    }
}
