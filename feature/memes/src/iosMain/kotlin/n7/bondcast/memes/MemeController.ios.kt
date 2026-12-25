package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.newSingleThreadContext
import n7.bondcast.home.HomeRoute
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.SettingsRepository
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np

@OptIn(ExperimentalForeignApi::class)
public fun stage(): Stage {
    val time = NanoTime { clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()).toLong() }
    return Stage(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
        speaker = IosSpeaker(time, newSingleThreadContext("memes-sound")),
        time = time,
    )
}

/** @param messages кто показывает и читает то, что зритель написал к заказу. */
public fun memeController(
    settings: SettingsRepository,
    homeRoute: HomeRoute,
    overlays: OverlayCompositor,
    stage: Stage,
    messages: ViewerMessages,
    faces: FaceStage? = null,
): MemeController {
    val scope = stage.scope
    val dir = ownDirectory("memes")
    val files = MemeFiles(FileSystem.SYSTEM, dir, freeBytes = { freeBytes(dir) })
    val api = MemeApiWithLogging(
        MemeApiWithHomeAddress(MemeApiImpl(HttpClient(Darwin) { memesDefaults() }, unmetered = ::isNetworkFree), homeRoute),
    )
    val player = MemePlayerImpl(
        files = files,
        decoder = IosPictureDecoder(),
        speaker = stage.speaker,
        overlays = overlays,
        time = stage.time,
        io = Dispatchers.IO,
        pictures = newSingleThreadContext("memes-picture"),
        faces = faces,
    )
    return MemeControllerImpl(
        scope = scope,
        settings = settings.settings,
        library = { rewards -> MemeLibrary(scope, files, api, Dispatchers.IO, { settings.settings.first().memeServer() }, rewards) },
        queue = { volume, tell -> MemeQueue(stage.line, player, volume, tell = tell) },
        player = player,
        messages = messages,
    )
}

/** Разговор со своим сервером для остальных: тот же HTTP, та же подпись и тот же выбор адреса, что у мемов. */
public fun serverTalk(homeRoute: HomeRoute): ServerTalk = ServerTalkWithHomeAddress(ServerTalkImpl(HttpClient(Darwin) { memesDefaults() }), homeRoute)

/** Папка [name] приложения. Не Caches: его система чистит сама. И мимо резервных копий — там этим данным делать нечего. */
@OptIn(ExperimentalForeignApi::class)
public fun ownDirectory(name: String): Path {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    val dir = "$support/$name"
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    NSURL.fileURLWithPath(dir).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    return dir.toPath()
}

/** Не узнали — места нет: лучше не скачать, чем забить телефон. */
@OptIn(ExperimentalForeignApi::class)
private fun freeBytes(dir: Path): Long {
    val disk = NSFileManager.defaultManager.attributesOfFileSystemForPath(dir.toString(), null)
    return (disk?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0
}
