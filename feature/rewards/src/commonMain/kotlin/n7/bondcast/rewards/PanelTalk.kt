package n7.bondcast.rewards

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchChannel
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.logging.Log
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.MemePlace

/** Что телефон рассказывает панели. @param rewards null — список неизвестен. @param place общее место мемов в кадре. */
internal data class Told(
    val device: String,
    val air: Boolean,
    val access: TwitchAccess,
    val channel: TwitchChannel?,
    val rewards: List<TwitchReward>?,
    val orders: List<Order>,
    val place: MemePlace,
)

internal sealed interface PanelReply {
    /**
     * @param bound награды с мемом. @param played заказы, сыгранные другими телефонами.
     * @param library какая библиотека мемов готова; null — ещё готовится.
     * @param speak у каких наград читать сообщение вслух; null — панель этого ещё не умеет.
     */
    data class Ready(
        val commands: List<JsonObject>,
        val bound: Set<String>,
        val played: Set<String>,
        val library: String? = null,
        val speak: Set<String>? = null,
    ) : PanelReply
    data class Trouble(val cause: String) : PanelReply
}

/** Разговор с панелью: `POST /v1/rewards` в docs/memes.md. Не бросает, кроме отмены. */
internal interface PanelTalk {
    /** Панель держит ответ, пока ей нечего сказать, — до 25 с. */
    suspend fun tell(server: MemeServer, told: Told, results: List<JsonObject>): PanelReply
}

internal class PanelTalkImpl(private val talk: ServerTalk) : PanelTalk {

    override suspend fun tell(server: MemeServer, told: Told, results: List<JsonObject>): PanelReply {
        val question = ServerQuestion("/v1/rewards", "rewards", "v1-rewards", MAX_REPLY, WAIT_MS) { nonce ->
            PanelJson.write(nonce, told, results).toString().encodeToByteArray()
        }
        return when (val reply = talk.ask(server, question)) {
            is ServerReply.Own -> runCatching { PanelJson.read(reply.text) }.getOrNull() ?: PanelReply.Trouble("непонятный ответ")
            is ServerReply.Refused -> PanelReply.Trouble("код ${reply.code}")
            is ServerReply.Silent -> PanelReply.Trouble(reply.cause)
        }
    }

    private companion object {
        const val MAX_REPLY = 1024L * 1024

        /** Дольше, чем панель держит ответ: иначе телефон рвал бы каждый спокойный запрос. */
        const val WAIT_MS = 45_000L
    }
}

/** Опрос идёт по кругу часами, поэтому в журнал — только перемены. */
internal class PanelTalkWithLogging(private val origin: PanelTalk) : PanelTalk {

    private var last = ""

    override suspend fun tell(server: MemeServer, told: Told, results: List<JsonObject>): PanelReply =
        origin.tell(server, told, results).also { reply ->
            val said = when (reply) {
                is PanelReply.Ready -> "на связи, наград с мемом ${reply.bound.size}"
                is PanelReply.Trouble -> "не отвечает: ${reply.cause}"
            }
            if (said != last) Log.i(TAG, "панель $said")
            last = said
        }

    private companion object {
        const val TAG = "Rewards"
    }
}

/** Сервер не примет рассказ целиком, если в нём непонятно хоть одно поле, поэтому непохожее на правду правим здесь. */
internal object PanelJson {

    private val id = Regex("[A-Za-z0-9_-]{1,64}")
    private val color = Regex("#[0-9A-Fa-f]{6}")
    private const val IMAGES = "https://static-cdn.jtvnw.net/"

    /** Цвет Twitch по умолчанию. */
    private const val NO_COLOR = "#9147FF"

    fun write(nonce: String, told: Told, results: List<JsonObject>): JsonObject = buildJsonObject {
        put("nonce", nonce)
        put("device", told.device)
        put("air", told.air)
        put(
            "access",
            when (told.access) {
                TwitchAccess.READY -> "ready"
                TwitchAccess.NEEDS_LOGIN -> "login"
                TwitchAccess.LOGGED_OUT -> "logged_out"
            },
        )
        val place = told.place
        if (listOf(place.x, place.y, place.size).all { it.isFinite() }) putJsonObject("place") {
            put("x", place.x.coerceIn(0f, 1f))
            put("y", place.y.coerceIn(0f, 1f))
            put("size", place.size.coerceIn(MemePlace.MIN_SIZE, 1f))
        }
        val channel = told.channel
        if (channel == null) put("channel", JsonNull) else putJsonObject("channel") {
            put("id", channel.id)
            put("login", channel.login)
        }
        val rewards = told.rewards
        put("rewards", if (rewards == null) JsonNull else JsonArray(rewards.map(::reward)))
        putJsonArray("orders") {
            told.orders.filter { id.matches(it.id) && id.matches(it.rewardId) }.forEach { order ->
                addJsonObject {
                    put("id", order.id)
                    put("rewardId", order.rewardId)
                    put("title", order.title.take(200))
                    put("user", order.user.take(100))
                    put("cost", order.cost.coerceAtLeast(0))
                    put("at", order.at.coerceAtLeast(0))
                    put("state", order.state.name.lowercase())
                    put("auto", order.auto)
                    put("managed", order.managed == true)
                }
            }
        }
        put("results", JsonArray(results))
    }

    fun reward(reward: TwitchReward): JsonObject = buildJsonObject {
        put("id", reward.id)
        put("title", reward.title.take(200))
        put("cost", reward.cost.coerceAtLeast(0))
        put("enabled", reward.enabled)
        put("managed", reward.managed)
        put("prompt", reward.prompt.take(500))
        put("color", reward.color.takeIf(color::matches) ?: NO_COLOR)
        put("input", reward.input)
        put("paused", reward.paused)
        put("cooldownSec", reward.cooldownSec.coerceAtLeast(0))
        put("maxPerStream", reward.maxPerStream.coerceAtLeast(0))
        put("maxPerUser", reward.maxPerUser.coerceAtLeast(0))
        put("image", reward.image?.takeIf { it.startsWith(IMAGES) })
    }

    fun read(text: String): PanelReply {
        val json = Json.parseToJsonElement(text).jsonObject
        return when (val state = json.text("state")) {
            "ready" -> PanelReply.Ready(
                commands = (json["commands"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>(),
                bound = json.strings("bound"),
                played = json.strings("played"),
                library = json.text("library"),
                speak = if ("speak" in json) json.strings("speak") else null,
            )
            "panel" -> PanelReply.Trouble("за сервером молчит")
            else -> PanelReply.Trouble("состояние $state")
        }
    }

    // без списка ответа нет: принять его за пустой значило бы забыть, у каких наград есть мем
    private fun JsonObject.strings(key: String): Set<String> =
        (getValue(key) as JsonArray).mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.contentOrNull }
}

internal fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
