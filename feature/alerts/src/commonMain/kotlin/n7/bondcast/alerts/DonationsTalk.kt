package n7.bondcast.alerts

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import n7.bondcast.donations.DonationsState
import n7.bondcast.logging.Log
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.CardPlace
import n7.bondcast.settings.StreamSettings
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt

/** Что телефон рассказывает панели. */
internal data class DonationsTold(val device: String, val air: Boolean, val snapshot: JsonObject) {
    /** По ней панель узнаёт, есть ли у неё уже этот снимок. */
    val version: String = snapshot.toString().encodeUtf8().sha256().hex().take(32)
}

internal sealed interface DonationsReply {
    /** @param known версия снимка, который есть у панели; null — никакого. @param isOpen на раздел «Донаты» сейчас смотрят. */
    data class Ready(val known: String?, val isOpen: Boolean, val commands: List<JsonObject>) : DonationsReply
    data class Trouble(val cause: String) : DonationsReply
}

/** Разговор с панелью: `POST /v1/donations` в docs/donations.md. Не бросает, кроме отмены. */
internal interface DonationsTalk {
    /** Панель держит ответ, пока ей нечего сказать, — до 25 с. */
    suspend fun tell(server: MemeServer, told: DonationsTold, withSnapshot: Boolean, results: List<JsonObject>): DonationsReply
}

internal class DonationsTalkImpl(private val talk: ServerTalk) : DonationsTalk {

    override suspend fun tell(server: MemeServer, told: DonationsTold, withSnapshot: Boolean, results: List<JsonObject>): DonationsReply {
        val question = ServerQuestion("/v1/donations", "donations", "v1-donations", MAX_REPLY, WAIT_MS) { nonce ->
            DonationsJson.write(nonce, told, withSnapshot, results).toString().encodeToByteArray()
        }
        return when (val reply = talk.ask(server, question)) {
            is ServerReply.Own -> runCatching { DonationsJson.read(reply.text) }.getOrNull() ?: DonationsReply.Trouble("непонятный ответ")
            is ServerReply.Refused -> DonationsReply.Trouble("код ${reply.code}")
            is ServerReply.Silent -> DonationsReply.Trouble(reply.cause)
        }
    }

    private companion object {
        const val MAX_REPLY = 256L * 1024

        /** Дольше, чем панель держит ответ: иначе телефон рвал бы каждый спокойный запрос. */
        const val WAIT_MS = 45_000L
    }
}

/** Опрос идёт по кругу часами, поэтому в журнал — только перемены. */
internal class DonationsTalkWithLogging(private val origin: DonationsTalk) : DonationsTalk {

    private var last = ""

    override suspend fun tell(server: MemeServer, told: DonationsTold, withSnapshot: Boolean, results: List<JsonObject>): DonationsReply =
        origin.tell(server, told, withSnapshot, results).also { reply ->
            val said = if (reply is DonationsReply.Trouble) "не отвечает: ${reply.cause}" else "на связи"
            if (said != last) Log.i("Donations", "панель $said")
            last = said
        }
}

internal object DonationsJson {

    /** Снимок сверх этого сервер не примет целиком. */
    private const val MAX_DONATIONS = 100
    private const val MAX_NAME = 100
    private const val MAX_AMOUNT = 60
    private const val MAX_TEXT = 400

    /** Дальше JavaScript путает номера. */
    private const val MAX_ID = (1L shl 53) - 1

    fun snapshot(state: DonationDeskState, settings: StreamSettings): JsonObject = buildJsonObject {
        put(
            "login",
            when (state.login) {
                DonationsState.LIVE -> "live"
                DonationsState.CONNECTING -> "connecting"
                DonationsState.NEEDS_LOGIN -> "login"
                DonationsState.LOGGED_OUT -> "logged_out"
            },
        )
        put("enabled", settings.donationsEnabled)
        put("voice", settings.donationsVoice)
        put("volume", (settings.memesVolume * 100).roundToInt().coerceIn(0, 100))
        putJsonObject("place") {
            put("x", settings.cardPlace.x)
            put("y", settings.cardPlace.y)
        }
        putJsonArray("donations") {
            state.recent.filter { it.id in 0..MAX_ID }.take(MAX_DONATIONS).forEach { donation ->
                addJsonObject {
                    put("id", donation.id)
                    put("name", donation.name.take(MAX_NAME))
                    put("amount", donation.amount.take(MAX_AMOUNT))
                    put("text", donation.text.take(MAX_TEXT))
                    put("isVoice", donation.isVoice)
                    put("at", donation.atMs.coerceAtLeast(0))
                    put("state", donation.status.name.lowercase())
                }
            }
        }
    }

    fun write(nonce: String, told: DonationsTold, withSnapshot: Boolean, results: List<JsonObject>): JsonObject = buildJsonObject {
        put("nonce", nonce)
        put("device", told.device)
        put("air", told.air)
        put("version", told.version)
        put("snapshot", if (withSnapshot) told.snapshot else JsonNull)
        put("results", JsonArray(results))
    }

    /** @param refusal null — сделано. */
    fun result(id: String, refusal: String?): JsonObject = buildJsonObject {
        put("id", id)
        put("ok", refusal == null)
        if (refusal != null) put("code", refusal)
    }

    /** null — непонятное. */
    fun place(json: JsonElement): CardPlace? {
        fun share(name: String) = ((json as? JsonObject)?.get(name) as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        return CardPlace(x = share("x") ?: return null, y = share("y") ?: return null)
    }

    fun read(text: String): DonationsReply {
        val json = Json.parseToJsonElement(text).jsonObject
        return when (val state = (json["state"] as? JsonPrimitive)?.contentOrNull) {
            "ready" -> DonationsReply.Ready(
                known = (json["known"] as? JsonPrimitive)?.contentOrNull,
                isOpen = (json["isOpen"] as? JsonPrimitive)?.booleanOrNull == true,
                commands = (json["commands"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>(),
            )
            "panel" -> DonationsReply.Trouble("за сервером молчит")
            else -> DonationsReply.Trouble("состояние $state")
        }
    }
}
