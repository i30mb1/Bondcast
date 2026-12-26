package n7.bondcast.memes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import n7.bondcast.settings.MemePlace

/** Файл мема. Имя на диске — [sha256]: другого имени у него нет. */
internal data class MemeFile(val sha256: String, val size: Long)

/**
 * Есть хотя бы одно из четырёх: [sound], [frames], [face] или [speak].
 *
 * @param full во весь кадр, где бы ни стояли остальные. @param speak после мема прочесть вслух, что написал зритель.
 * @param place своё место в кадре; null — общее, из настроек.
 * @param isFaceAbsent эффект на лицах заказан, но на телефон ещё не скачан: сыграет только сообщение.
 */
internal data class Meme(
    val reward: String,
    val title: String,
    val durationMs: Long,
    val gainDb: Float,
    val sound: MemeFile?,
    val frames: MemeFile?,
    val full: Boolean = false,
    val speak: Boolean = false,
    val face: FaceMeme? = null,
    val place: MemePlace? = null,
    val isFaceAbsent: Boolean = false,
) {
    /** Самого мема нет: только прочесть сообщение. */
    val isOnlySpeech: Boolean get() = sound == null && frames == null && face == null

    /** Со звуком и без эффекта на лицах: без камеры зритель его всё равно услышит. */
    val isHeardAlone: Boolean get() = sound != null && face == null

    val files: List<MemeFile> get() = listOfNotNull(sound, frames)
}

internal data class MemeList(val version: String, val memes: List<Meme>) {
    /** Разные мемы могут ссылаться на один файл — на диске он один. */
    val files: List<MemeFile> get() = memes.flatMap { it.files }.distinctBy { it.sha256 }

    /** Награды с эффектом на лицах. */
    val faces: Set<String> get() = memes.filter { it.face != null }.map { it.reward }.toSet()
}

/** Список мемов в JSON: в том же виде приходит с сервера и лежит на диске. */
internal object MemeListJson {

    private const val MAX_DURATION_MS = 60_000L
    private const val MAX_SOUND_BYTES = 5L * 1024 * 1024

    private val hash = Regex("[0-9a-f]{64}")

    /** Непохожий на правду мем пропускаем, остальные — в деле. null — это не список. */
    fun read(json: JsonObject): MemeList? {
        val memes = json["memes"] as? JsonArray ?: return null
        return MemeList(json.text("version").orEmpty(), memes.mapNotNull(::meme).distinctBy { it.reward })
    }

    fun read(text: String): MemeList? = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let(::read)

    fun write(list: MemeList): String = buildJsonObject {
        put("version", list.version)
        putJsonArray("memes") {
            list.memes.forEach { meme ->
                addJsonObject {
                    put("reward", meme.reward)
                    put("title", meme.title)
                    put("durationMs", meme.durationMs)
                    put("gainDb", meme.gainDb)
                    put("full", meme.full)
                    put("speak", meme.speak)
                    meme.face?.let { face ->
                        putJsonObject("face") {
                            put("look", face.look)
                            put("everyone", face.everyone)
                            face.parts?.let { parts -> putJsonArray("parts") { parts.forEach { add(it) } } }
                        }
                    }
                    meme.place?.let { place ->
                        putJsonObject("place") {
                            put("x", place.x)
                            put("y", place.y)
                            put("size", place.size)
                        }
                    }
                    mapOf("sound" to meme.sound, "frames" to meme.frames).forEach { (key, file) ->
                        if (file == null) put(key, JsonNull) else putJsonObject(key) {
                            put("sha256", file.sha256)
                            put("size", file.size)
                        }
                    }
                }
            }
        }
    }.toString()

    private fun meme(element: JsonElement): Meme? {
        val json = element as? JsonObject ?: return null
        val sound = file(json["sound"], MAX_SOUND_BYTES)
        val frames = file(json["frames"], FramePack.MAX_BYTES)
        val speak = (json["speak"] as? JsonPrimitive)?.booleanOrNull == true
        val face = face(json["face"])
        val hasMeme = sound != null || frames != null || face != null
        if (!hasMeme && !speak) return null
        return Meme(
            reward = json.text("reward")?.takeIf { it.isNotEmpty() } ?: return null,
            title = json.text("title").orEmpty(),
            durationMs = if (!hasMeme) 0 else (json["durationMs"] as? JsonPrimitive)?.longOrNull?.takeIf { it in 1..MAX_DURATION_MS } ?: return null,
            gainDb = (json["gainDb"] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() } ?: 0f,
            sound = sound,
            frames = frames,
            full = (json["full"] as? JsonPrimitive)?.booleanOrNull == true,
            speak = speak,
            face = face,
            place = place(json["place"]),
        )
    }

    private fun face(element: JsonElement?): FaceMeme? {
        val json = element as? JsonObject ?: return null
        val look = json.text("look")?.takeIf { it.isNotEmpty() } ?: return null
        return FaceMeme(
            look,
            everyone = (json["everyone"] as? JsonPrimitive)?.booleanOrNull == true,
            parts = (json["parts"] as? JsonArray)?.mapNotNull { part -> (part as? JsonPrimitive)?.takeIf { it.isString }?.content },
        )
    }

    /** Непонятное место — не повод терять мем: встанет на общее. */
    private fun place(element: JsonElement?): MemePlace? {
        val json = element as? JsonObject ?: return null
        fun share(key: String, from: Float) = (json[key] as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull?.takeIf { it in from..1f }
        return MemePlace(
            x = share("x", 0f) ?: return null,
            y = share("y", 0f) ?: return null,
            size = share("size", MemePlace.MIN_SIZE) ?: return null,
        )
    }

    /** sha256 станет именем файла, поэтому ничего, кроме шестнадцатеричных знаков. */
    private fun file(element: JsonElement?, maxBytes: Long): MemeFile? {
        val json = element as? JsonObject ?: return null
        val sha256 = json.text("sha256")?.takeIf(hash::matches) ?: return null
        val size = (json["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it in 1..maxBytes } ?: return null
        return MemeFile(sha256, size)
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
