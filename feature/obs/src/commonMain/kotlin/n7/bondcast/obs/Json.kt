package n7.bondcast.obs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/*
 * Чтение JSON obs-websocket в духе org.json: get* — обязательное поле (нет — исключение),
 * opt* — необязательное. Протокол разбираем по полям, без моделей: полей мало, а событий много.
 */

internal val ObsJson: Json = Json { ignoreUnknownKeys = true }

internal fun parseObject(text: String): JsonObject = ObsJson.parseToJsonElement(text).jsonObject

internal fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

internal fun JsonObject.optObj(key: String): JsonObject? = (get(key) as? JsonObject)

internal fun JsonObject.array(key: String): JsonArray = getValue(key).jsonArray

internal fun JsonArray.strings(): List<String> = map { it.jsonPrimitive.content }

internal fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

internal fun JsonObject.optString(key: String, fallback: String = ""): String =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fallback

internal fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

internal fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.long

internal fun JsonObject.optLong(key: String): Long = (get(key) as? JsonPrimitive)?.let { runCatching { it.long }.getOrNull() } ?: 0L

internal fun JsonObject.double(key: String): Double = getValue(key).jsonPrimitive.double

internal fun JsonObject.bool(key: String): Boolean = getValue(key).jsonPrimitive.boolean
