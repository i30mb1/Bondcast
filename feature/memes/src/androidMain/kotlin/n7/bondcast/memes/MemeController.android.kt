package n7.bondcast.memes

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import n7.bondcast.home.HomeRoute
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.settings.SettingsRepository
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.Executors

public fun stage(context: Context): Stage {
    val app = context.applicationContext
    val time = NanoTime { System.nanoTime() }
    return Stage(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
        speaker = MemeSpeakerAtFullVolume(
            AndroidSpeaker(app, time, oneThread("memes-sound", Process.THREAD_PRIORITY_URGENT_AUDIO)),
            AndroidPhoneVolume(app.getSystemService(AudioManager::class.java)),
        ),
        time = time,
    )
}

/** @param messages кто показывает и читает то, что зритель написал к заказу. */
public fun memeController(
    context: Context,
    settings: SettingsRepository,
    homeRoute: HomeRoute,
    overlays: OverlayCompositor,
    stage: Stage,
    messages: ViewerMessages,
    faces: FaceStage? = null,
): MemeController {
    val app = context.applicationContext
    val scope = stage.scope
    // не кэш: его система чистит сама. И мимо резервных копий — мемы всегда можно забрать с сервера заново
    val dir = File(app.noBackupFilesDir, "memes")
    val files = MemeFiles(FileSystem.SYSTEM, dir.toOkioPath(), freeBytes = { app.noBackupFilesDir.usableSpace })
    val api = MemeApiWithLogging(
        MemeApiWithHomeAddress(MemeApiImpl(HttpClient(OkHttp) { memesDefaults() }, unmetered = { app.isUnmetered() }), homeRoute),
    )
    val player = MemePlayerImpl(
        files = files,
        decoder = AndroidPictureDecoder(),
        speaker = stage.speaker,
        overlays = overlays,
        time = stage.time,
        io = Dispatchers.IO,
        pictures = oneThread("memes-picture", Process.THREAD_PRIORITY_DEFAULT),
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
public fun serverTalk(homeRoute: HomeRoute): ServerTalk = ServerTalkWithHomeAddress(ServerTalkImpl(HttpClient(OkHttp) { memesDefaults() }), homeRoute)

private fun Context.isUnmetered(): Boolean {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
}

/** @param priority из [Process]: у Java своя шкала, и «очень срочно» в ней нет. */
private fun oneThread(name: String, priority: Int): CoroutineDispatcher = Executors.newSingleThreadExecutor { work ->
    Thread(
        {
            Process.setThreadPriority(priority)
            work.run()
        },
        name,
    )
}.asCoroutineDispatcher()
