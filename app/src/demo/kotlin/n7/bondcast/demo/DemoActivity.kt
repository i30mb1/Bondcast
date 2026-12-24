package n7.bondcast.demo

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import n7.bondcast.AppTheme
import n7.bondcast.alerts.donationDesk
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.memes.stage
import n7.bondcast.obs.ObsController
import n7.bondcast.overlay.OverlayPoint
import n7.bondcast.overlay.overlayCompositor
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import n7.bondcast.steps.StepsOverlay
import n7.bondcast.stream.LinkWatch
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.stream.StreamController
import n7.bondcast.stream.StreamForeground
import n7.bondcast.stream.donationWords
import n7.bondcast.stream.memesAir
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.ui.DonationsPart
import n7.bondcast.ui.SettingsScreen
import n7.bondcast.ui.StreamScreen
import n7.bondcast.ui.rememberVotingPart
import n7.bondcast.voice.phoneVoice
import java.io.File

/**
 * Экраны приложения с подставными сетями, чатом, шагами и нагревом: снимки всех состояний и замер нагрузки интерфейса.
 *
 * adb shell am start -S -n n7.bondcast.demo/n7.bondcast.demo.DemoActivity --es scene cafe --ei steps 4218
 * Донат в кадре: --es donation long. Все параметры — в [DemoScene].
 */
internal class DemoActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // приложение тёмное при любой теме телефона: значки системы всегда светлые
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val scene = DemoScene(intent)
        val graph = graph?.takeIf { savedInstanceState != null } ?: DemoGraph(scene, applicationContext).also {
            graph?.close()
            graph = it
        }
        if (scene.trace) RecompositionCount.start()
        setContent { AppTheme { DemoApp(graph) } }
    }

    private companion object {
        /** Смена языка и шрифта пересоздаёт экран, а эфир при этом идёт дальше. */
        var graph: DemoGraph? = null
    }
}

internal class DemoGraph(val scene: DemoScene, context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(DemoStore())
    val mitigations = ThermalMitigations().apply { setPreviewEnabled(scene.preview) }
    val controller = StreamController(
        settingsRepository = settings,
        srtlaClient = DemoLinks(scene, scope),
        mitigations = mitigations,
        foreground = object : StreamForeground {
            override fun start() = Unit
            override fun stop() = Unit
        },
        engineFactory = { DemoEngine(scene) },
    )
    val watch = LinkWatch(controller, scope)
    val thermal = DemoThermal(scene)
    val chat = DemoChat(scene, scope)
    val steps = DemoSteps(scene.steps, scene.stepsSensor)
    val stepsOverlay = StepsOverlay().apply { position = OverlayPoint(scene.stepsX, scene.stepsY) }
    val compositor = overlayCompositor()
    val camera = DemoCamera(stepsOverlay.takeIf { scene.steps >= 0 }, compositor.takeIf { scene.donation.isNotEmpty() })
    val telemetry = DemoTelemetry(scene)
    val voting = DemoVoting(scene, scope).takeIf { scene.vote.isNotEmpty() }?.apply { start() }
    val donations: DonationsPart?
    private val stage = (if (scene.donation.isEmpty()) null else stage(context))

    init {
        donations = stage?.let { stage ->
            // мемов в демо нет, а в приложении об эфире очереди говорят они
            scope.launch { controller.memesAir().collect { stage.air(it.state, it.unseenMs) } }
            // настоящие очередь, карточка, звук и голос; список — в своей папке, чтобы не попасть в список стримера
            val folder = "donations-demo"
            DemoDonationList(File(context.noBackupFilesDir, folder)).prepare(scene.donation)
            // адрес сервера в демо выдуманный: читает сам телефон
            val voice = phoneVoice(context)
            val desk = donationDesk(context, settings, compositor, stage, DemoDonations(scene, scope), voice, ::donationWords, folder)
            DonationsPart(desk.apply { start() })
        }
    }

    val obs = ObsController(
        settings,
        object : HomeRoute {
            // «дома»: иначе пульт пошёл бы на выдуманный внешний адрес, а не на подставной OBS
            override suspend fun hostFor(server: HomeServer): String? = server.hosts.first()
            override fun failed(host: String?) = Unit
            override fun forget() = Unit
        },
    )

    init {
        scope.launch {
            settings.save(
                StreamSettings(
                    streamName = "livestream",
                    bondingEnabled = scene.bonding,
                    srtlaHost = scene.obsHost.ifEmpty { if (scene.server) "203.0.113.7" else "" },
                    // пульт идёт через сервер: здесь он ненастоящий, поэтому и порт не 5000
                    srtlaPort = if (scene.obsHost.isEmpty()) 5000 else 45_455,
                    host = if (scene.server) "203.0.113.7" else "",
                    homeHost = if (scene.server && scene.obsHost.isEmpty()) "192.168.1.10" else "",
                    telemetryEnabled = true,
                    telemetryPassword = if (scene.server) "demo" else "",
                    expertMode = scene.expert,
                    // вернулся из «Эксперта» со своими числами
                    videoBitrateKbps = if (scene.custom) 8_000 else 4_500,
                    onboardingCompleted = true,
                    chatEnabled = scene.chatPerSecond >= 0,
                    chatShowNicknames = scene.nicknames,
                    chatChannel = scene.channel,
                    chatOtherChannel = scene.channel,
                    stepsOverlayEnabled = scene.steps >= 0,
                    stepsOverlayX = scene.stepsX,
                    stepsOverlayY = scene.stepsY,
                    twitchDirectEnabled = scene.twitch,
                ),
            )
            if (scene.name != "idle" && !scene.openSettings) controller.start()
        }
    }

    fun close() {
        controller.close()
        obs.close()
        stage?.scope?.cancel()
        scope.cancel()
    }
}

@Composable
private fun DemoApp(graph: DemoGraph) {
    val settings by graph.settings.settings.collectAsState(initial = null)
    val scene = graph.scene
    val scope = rememberCoroutineScope()
    // Twitch отдаёт до тысячи имён: с --ei viewers 1000 видно, как открывается окно на большом канале
    val viewerNames = remember { List(scene.viewers.coerceIn(0, MAX_NAMES)) { "viewer_$it" } }
    var showSettings by rememberSaveable { mutableStateOf(scene.openSettings) }
    if (scene.trace) {
        LaunchedEffect(Unit) {
            delay(WARM_UP_MS)
            RecompositionCount.dump()
            while (true) {
                delay(60_000)
                RecompositionCount.dump()
            }
        }
    }
    val current = settings?.takeIf { it.onboardingCompleted } ?: return
    if (showSettings) {
        SettingsScreen(
            initial = current,
            onSave = { new -> scope.launch { graph.settings.save(new) } },
            onBack = { showSettings = false },
            twitchLoggedIn = scene.viewers > 0,
            onTwitchLogin = {},
            onTwitchLogout = {},
            onFetchTwitchStreamKey = { null },
            telemetry = graph.telemetry,
        )
    } else {
        StreamScreen(
            controller = graph.controller,
            linkWatch = graph.watch,
            settings = current,
            onOpenSettings = { showSettings = true },
            onUpdateSettings = { new -> scope.launch { graph.settings.save(new) } },
            thermalMonitor = graph.thermal,
            mitigations = graph.mitigations,
            obsController = graph.obs,
            chatController = graph.chat,
            overlayCompositor = graph.compositor,
            stepsCounter = graph.steps,
            stepsOverlay = graph.stepsOverlay,
            twitchStatus = if (scene.viewers > 0) "Вошёл: bondcast" else "Не выполнен вход в Twitch",
            twitchLoggedIn = scene.viewers > 0,
            onTwitchLogin = {},
            onTwitchLogout = {},
            twitchViewerCount = scene.viewers.takeIf { it > 0 },
            twitchViewerNames = viewerNames,
            cameraHost = graph.camera,
            serverTrouble = scene.trouble?.let { ServerTrouble.valueOf(it) },
            voting = graph.voting?.let { rememberVotingPart(it, TwitchAuthState.LoggedOut) },
            donations = graph.donations,
        )
    }
}

private const val WARM_UP_MS = 20_000L
private const val MAX_NAMES = 1_000
