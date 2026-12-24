package n7.bondcast.chat.twitch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlin.time.Instant

/*
 * Чтение JSON Twitch в духе org.json, которым модуль пользовался до KMP: get* — обязательное
 * поле (нет — исключение), opt* — необязательное. Ответы Helix и EventSub разбираем по полям,
 * без моделей: полей нужно мало, а схемы у Twitch большие.
 */

internal val TwitchJson: Json = Json { ignoreUnknownKeys = true }

internal fun parseObject(text: String): JsonObject = TwitchJson.parseToJsonElement(text).jsonObject

internal fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

internal fun JsonObject.optObj(key: String): JsonObject? = get(key) as? JsonObject

internal fun JsonObject.optArray(key: String): JsonArray? = get(key) as? JsonArray

internal fun JsonObject.string(key: String): String {
    val value = getValue(key).jsonPrimitive
    if (value is JsonNull) throw IllegalArgumentException("$key = null")
    return value.content
}

/** Как org.json optString: число отдаётся строкой, нет поля или null — [fallback]. */
internal fun JsonObject.optString(key: String, fallback: String = ""): String {
    val value = get(key) as? JsonPrimitive ?: return fallback
    return if (value is JsonNull) fallback else value.content
}

internal fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

internal fun JsonObject.optInt(key: String, fallback: Int): Int = (get(key) as? JsonPrimitive)?.intOrNull ?: fallback

internal fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.long

internal fun JsonObject.optLong(key: String, fallback: Long): Long = (get(key) as? JsonPrimitive)?.longOrNull ?: fallback

/** Время вида 2026-12-24T10:15:30.123456789Z — в мс от 1970; нет поля или там не время — null. */
internal fun JsonObject.optTimeMs(key: String): Long? = Instant.parseOrNull(optString(key))?.toEpochMilliseconds()

/** Массив строк (scopes): элементы-не строки пропускаются. */
internal fun JsonArray.strings(): Set<String> = mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

internal fun JsonArray.objects(): List<JsonObject> = map { it.jsonObject }

internal fun JsonObject.array(key: String): JsonArray = getValue(key).jsonArray
