package n7.bondcast.memes

import n7.bondcast.home.HomeServer
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress

/** @param home тот же сервер в домашней сети, см. [MemeApiWithHomeAddress]. */
internal data class MemeServer(val address: TelemetryAddress, val password: String, val home: HomeServer? = null)

/** null — своего сервера нет. «Twitch напрямую» не мешает: эфир идёт мимо сервера, а мемы лежат на нём. */
internal fun StreamSettings.memeServer(): MemeServer? {
    val own = copy(twitchDirectEnabled = false)
    val address = own.telemetryAddress ?: return null
    return if (telemetryPassword.isBlank()) null else MemeServer(address, telemetryPassword, own.homeServer)
}

internal sealed interface ListReply {
    /** Ответил свой сервер: подпись сошлась. */
    data class Known(val list: MemeList) : ListReply
    data object PanelOff : ListReply
    data object WrongPassword : ListReply

    /** Сервер прежней версии: про мемы он ещё не знает. */
    data object OldServer : ListReply
    data class Silent(val cause: String) : ListReply
}

internal enum class FileReply {
    /** Сервер отдал всё, что хотел. Цел ли файл, решает тот, кто пишет. */
    DONE,

    /** Файла больше нет: список устарел. */
    GONE,

    /** Смещение больше файла: начало у нас не от него. */
    PAST_END,

    /** Прислали больше, чем обещал список. */
    TOO_LONG,
    BUSY,
    WRONG_PASSWORD,
    SILENT,
}

/** Мемы на своём сервере: docs/memes.md. Не бросает, кроме отмены и ошибок самого [FileSink]. */
internal interface MemeApi {
    suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply

    /** Байты файла с [offset] до конца. */
    suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply

    /** Дорога до сервера бесплатная: качать можно без спроса. */
    suspend fun isFree(server: MemeServer): Boolean
}

internal fun interface FileSink {
    /** @throws StorageException писать некуда. */
    suspend fun write(bytes: ByteArray, count: Int)
}

/** Не записалось на диск. Отдельный тип, чтобы не спутать с обрывом сети. */
internal class StorageException(cause: Throwable) : Exception(cause)
