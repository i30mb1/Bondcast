package n7.bondcast.donations

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Чужие ответы: поле может пропасть или сменить тип, и приложение от этого падать не должно. */
internal object DonationJson {

    fun read(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject

    /** null — без номера, имени и суммы донат не показать. */
    fun donation(json: JsonObject, isLate: Boolean): Donation? {
        val isVoice = json.text("message_type") == "audio"
        val message = json.text("message").orEmpty()
        return Donation(
            id = json.text("id")?.toLongOrNull() ?: return null,
            userName = json.text("username").orEmpty().trim(),
            text = if (isVoice) "" else message.trim(),
            amount = json.text("amount")?.toDoubleOrNull() ?: return null,
            currency = json.text("currency") ?: return null,
            ownAmount = json.text("amount_in_user_currency")?.toDoubleOrNull(),
            voiceUrl = message.takeIf { isVoice && it.startsWith("https://") },
            isLate = isLate,
        )
    }
}

internal fun JsonObject.child(key: String): JsonObject? = get(key) as? JsonObject

internal fun JsonObject.list(key: String): List<JsonElement> = (get(key) as? JsonArray).orEmpty()

/** Число и строка здесь равны: номера сервисы присылают и так и так. */
internal fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
