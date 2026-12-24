package n7.bondcast.chat.twitch

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Routing
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile

/** Баллы канала у поддельного Twitch: награды и заказы по правилам из его описания. */
internal class FakePoints {

    class Reward(val id: String, val isOurs: Boolean, val fields: Map<String, JsonElement>) {
        val title get() = (fields.getValue("title") as JsonPrimitive).content
    }

    class Order(val id: String, val reward: String, val status: String = "UNFULFILLED", val redeemedAt: String = "2026-12-24T10:15:28.5Z")

    val rewards = MutableStateFlow<List<Reward>>(emptyList())
    val orders = MutableStateFlow<List<Order>>(emptyList())

    /** Все дошедшие просьбы: метод, путь после channel_points и строка запроса без канала. */
    val requests = MutableStateFlow<List<String>>(emptyList())

    /** Тела просьб, в том же порядке. */
    val bodies = MutableStateFlow<List<String>>(emptyList())

    /** Ответить на столько следующих просьб отказом «токен не годится». */
    @Volatile
    var rejectTokens = 0

    /** Отвечать этим вместо дела. */
    @Volatile
    var outage: Pair<HttpStatusCode, String>? = null

    /** Отказывать в создании этими словами. */
    @Volatile
    var refuseCreate: String? = null

    fun add(id: String, title: String, isOurs: Boolean = true, vararg more: Pair<String, JsonElement>) = rewards.update {
        it + Reward(id, isOurs, mapOf("title" to JsonPrimitive(title), "cost" to JsonPrimitive(100), "is_enabled" to JsonPrimitive(true)) + more)
    }

    fun install(routing: Routing) = with(routing) {
        get("$ROOT/custom_rewards") {
            call.serve {
                val onlyOurs = request.queryParameters["only_manageable_rewards"] == "true"
                data(rewards.value.filter { it.isOurs || !onlyOurs }.map(::json))
            }
        }
        post("$ROOT/custom_rewards") {
            call.serve { body ->
                val fields = parseObject(body)
                val title = fields.string("title")
                val refusal = refuseCreate
                when {
                    refusal != null -> refuse(refusal)
                    rewards.value.any { it.title.equals(title, ignoreCase = true) } -> refuse("CREATE_CUSTOM_REWARD_DUPLICATE_REWARD")
                    rewards.value.size >= 50 -> refuse("CREATE_CUSTOM_REWARD_TOO_MANY_REWARDS")
                    else -> {
                        val reward = Reward("new-${rewards.value.size}", isOurs = true, fields)
                        rewards.update { it + reward }
                        data(listOf(json(reward)))
                    }
                }
            }
        }
        patch("$ROOT/custom_rewards") {
            call.serve { body ->
                own(request.queryParameters["id"])?.let { old ->
                    val reward = Reward(old.id, isOurs = true, old.fields + parseObject(body))
                    rewards.update { all -> all.map { if (it.id == old.id) reward else it } }
                    data(listOf(json(reward)))
                }
            }
        }
        delete("$ROOT/custom_rewards") {
            call.serve {
                own(request.queryParameters["id"])?.let { old ->
                    rewards.update { it - old }
                    orders.update { all -> all.map { if (it.reward == old.id) it.with("FULFILLED") else it } }
                    respondText("", status = HttpStatusCode.NoContent)
                }
            }
        }
        get("$ROOT/custom_rewards/redemptions") {
            call.serve {
                val reward = own(request.queryParameters["reward_id"]) ?: return@serve
                val ids = request.queryParameters.getAll("id")
                val mine = orders.value.filter { it.reward == reward.id }
                if (ids != null) {
                    val found = mine.filter { it.id in ids }
                    if (found.isEmpty()) refuse("not found", HttpStatusCode.NotFound) else data(found.map(::json))
                } else {
                    val from = request.queryParameters["after"]?.toInt() ?: 0
                    val page = mine.filter { it.status == request.queryParameters["status"] }.drop(from).take(request.queryParameters["first"]!!.toInt())
                    // место следующей страницы Twitch называет и на последней
                    data(page.map(::json), if (page.isEmpty()) "{}" else """{"cursor":"${from + page.size}"}""")
                }
            }
        }
        patch("$ROOT/custom_rewards/redemptions") {
            call.serve { body ->
                val reward = own(request.queryParameters["reward_id"]) ?: return@serve
                val ids = request.queryParameters.getAll("id").orEmpty()
                val open = orders.value.filter { it.reward == reward.id && it.id in ids && it.status == "UNFULFILLED" }.map { it.with(parseObject(body).string("status")) }
                if (open.isEmpty()) return@serve refuse("none of the redemptions were found", HttpStatusCode.NotFound)
                orders.update { all -> all.map { order -> open.firstOrNull { it.id == order.id } ?: order } }
                data(open.map(::json))
            }
        }
    }

    private suspend fun ApplicationCall.serve(answer: suspend ApplicationCall.(body: String) -> Unit) {
        val body = receiveText()
        val query = request.queryParameters.entries().filter { it.key != "broadcaster_id" }.joinToString("&") { (key, values) -> "$key=${values.joinToString(",")}" }
        requests.update { it + "${request.local.method.value} ${request.local.uri.substringBefore('?').removePrefix(ROOT)} $query".trim() }
        bodies.update { it + body }
        val broken = outage
        when {
            rejectTokens > 0 -> {
                rejectTokens--
                refuse("Invalid OAuth token", HttpStatusCode.Unauthorized)
            }
            broken != null -> respondText(broken.second, ContentType.Application.Json, broken.first)
            else -> answer(body)
        }
    }

    /** Своя награда; иначе отказ уже отправлен. */
    private suspend fun ApplicationCall.own(id: String?): Reward? {
        val reward = rewards.value.firstOrNull { it.id == id }
        when {
            reward == null -> refuse("The custom reward specified in the id query parameter was not found.", HttpStatusCode.NotFound)
            !reward.isOurs -> refuse("The ID in the Client-Id header must match the client ID used to create the custom reward.", HttpStatusCode.Forbidden)
            else -> return reward
        }
        return null
    }

    private suspend fun ApplicationCall.refuse(message: String, status: HttpStatusCode = HttpStatusCode.BadRequest) =
        respondText("""{"error":"x","status":${status.value},"message":"$message"}""", ContentType.Application.Json, status)

    private suspend fun ApplicationCall.data(items: List<JsonElement>, pagination: String = "{}") =
        respondText("""{"data":${JsonArray(items)},"pagination":$pagination}""", ContentType.Application.Json)

    private fun Order.with(status: String) = Order(id, reward, status, redeemedAt)

    private fun json(order: Order): JsonElement = parseObject(
        """{"id":"${order.id}","user_id":"42","user_login":"lena","user_name":"Лена","user_input":"Привет ${order.id}","status":"${order.status}",""" +
            """"redeemed_at":"${order.redeemedAt}","reward":{"id":"${order.reward}","title":"Вжух","prompt":"","cost":100}}""",
    )

    private companion object {
        const val ROOT = "/helix/channel_points"

        fun json(reward: Reward): JsonElement {
            fun value(key: String) = reward.fields[key] ?: JsonPrimitive(false)
            fun limit(flag: String, name: String) = """{"is_enabled":${value(flag)},"$name":${reward.fields[name] ?: 0}}"""
            val prompt = reward.fields["prompt"] ?: JsonPrimitive("")
            val color = reward.fields["background_color"] ?: JsonPrimitive("#00E5CB")
            return JsonObject(
                parseObject(
                    """{"id":"${reward.id}","title":${reward.fields["title"]},"cost":${reward.fields["cost"]},"prompt":$prompt,"background_color":$color,""" +
                        """"image":${reward.fields["image"]},"is_enabled":${value("is_enabled")},"is_user_input_required":${value("is_user_input_required")},""" +
                        """"is_paused":false,"global_cooldown_setting":${limit("is_global_cooldown_enabled", "global_cooldown_seconds")},""" +
                        """"max_per_stream_setting":${limit("is_max_per_stream_enabled", "max_per_stream")},""" +
                        """"max_per_user_per_stream_setting":${limit("is_max_per_user_per_stream_enabled", "max_per_user_per_stream")}}""",
                ),
            )
        }
    }
}
