package n7.bondcast.obs

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// op-коды obs-websocket v5
internal const val OP_HELLO = 0
internal const val OP_IDENTIFY = 1
internal const val OP_IDENTIFIED = 2
internal const val OP_EVENT = 5
internal const val OP_REQUEST = 6
internal const val OP_RESPONSE = 7

/** WebSocket close code «неверный пароль» из спеки obs-websocket. */
internal const val CLOSE_AUTH_FAILED = 4009

/** Конверт сообщения: op + полезная нагрузка d. */
internal fun parseEnvelope(text: String): Pair<Int, JsonObject> {
    val message = parseObject(text)
    return message.int("op") to message.obj("d")
}

/**
 * Identify (op 1) в ответ на Hello (op 0). Блок authentication добавляется,
 * только если сервер прислал challenge; eventSubscriptions не задаём —
 * по умолчанию приходят все не-high-volume события.
 */
internal fun identifyJson(helloData: JsonObject, password: String): String {
    val auth = helloData.optObj("authentication")
    val token = auth?.let {
        if (password.isBlank()) throw ObsAuthException("OBS требует пароль, а он не задан")
        obsAuthToken(password, it.string("salt"), it.string("challenge"))
    }
    return buildJsonObject {
        put("op", OP_IDENTIFY)
        put(
            "d",
            buildJsonObject {
                put("rpcVersion", 1)
                if (token != null) put("authentication", token)
            },
        )
    }.toString()
}

internal fun requestJson(type: String, id: String, data: JsonObject? = null): String = buildJsonObject {
    put("op", OP_REQUEST)
    put(
        "d",
        buildJsonObject {
            put("requestType", type)
            put("requestId", id)
            if (data != null) put("requestData", data)
        },
    )
}.toString()

/**
 * Ответ на запрос (op 7): при успехе возвращает responseData (может быть пустым),
 * при отказе кидает ObsRequestException.
 */
internal fun unwrapResponse(d: JsonObject): JsonObject {
    val status = d.obj("requestStatus")
    if (!status.bool("result")) {
        throw ObsRequestException(status.int("code"), status.optString("comment").ifEmpty { null })
    }
    return d.optObj("responseData") ?: JsonObject(emptyMap())
}

/** GetSceneList: имена сцен сверху вниз как в OBS (сервер шлёт их в обратном порядке). */
internal fun parseSceneList(responseData: JsonObject): Pair<List<String>, String?> {
    val scenes = responseData.array("scenes")
        .map { it.jsonObject }
        .sortedByDescending { it.int("sceneIndex") }
        .map { it.string("sceneName") }
    val current = responseData.optString("currentProgramSceneName").ifEmpty { null }
    return scenes to current
}

internal fun parseStats(responseData: JsonObject): ObsStats = ObsStats(
    cpuUsage = responseData.double("cpuUsage"),
    activeFps = responseData.double("activeFps"),
    renderSkippedFrames = responseData.long("renderSkippedFrames"),
    renderTotalFrames = responseData.long("renderTotalFrames"),
    outputSkippedFrames = responseData.long("outputSkippedFrames"),
    outputTotalFrames = responseData.long("outputTotalFrames"),
)

/** Сырой статус стрима: kbps контроллер считает сам по дельте outputBytes. */
internal data class StreamStatusPayload(
    val active: Boolean,
    val timecode: String,
    val outputBytes: Long,
)

internal fun parseStreamStatus(responseData: JsonObject): StreamStatusPayload = StreamStatusPayload(
    active = responseData.bool("outputActive"),
    timecode = responseData.optString("outputTimecode", "00:00:00"),
    outputBytes = responseData.optLong("outputBytes"),
)

internal fun parseRecordStatus(responseData: JsonObject): ObsRecordStatus = ObsRecordStatus(
    active = responseData.bool("outputActive"),
    timecode = responseData.optString("outputTimecode", "00:00:00"),
)

// извлечение полей событий (op 5)
internal fun eventSceneName(eventData: JsonObject): String = eventData.string("sceneName")

internal fun eventOutputActive(eventData: JsonObject): Boolean = eventData.bool("outputActive")
