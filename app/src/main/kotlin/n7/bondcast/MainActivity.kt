package n7.bondcast

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.camerax.AndroidCameraHost
import n7.bondcast.chat.twitch.RewardsAccess
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.chat.twitch.pendingCode
import n7.bondcast.settings.needsLocalNetwork
import n7.bondcast.settings.usesLocalNetwork
import n7.bondcast.stream.ServerTrouble
import n7.bondcast.stream.StreamPhase
import n7.bondcast.ui.MemesLogin
import n7.bondcast.ui.MemesPart
import n7.bondcast.ui.SettingsScreen
import n7.bondcast.ui.StreamScreen

internal class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // приложение тёмное при любой теме телефона: значки системы всегда светлые
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val graph = appGraph()
        val override = launchOverride(intent)
        val seed = override?.change
        val autostart = override?.autostart == true
        if (seed != null) {
            lifecycleScope.launch {
                graph.settingsRepository.save(seed(graph.settingsRepository.settings.first()))
                if (autostart) graph.streamController.start()
            }
        }
        setContent {
            AppTheme {
                App(graph = graph, autostart = autostart && seed == null)
            }
        }
    }
}

private val requiredPermissions = arrayOf(
    Manifest.permission.CAMERA,
    Manifest.permission.RECORD_AUDIO,
)

@Composable
private fun App(graph: AppGraph, autostart: Boolean) {
    val context = LocalContext.current

    fun requiredGranted(): Boolean = requiredPermissions.all { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    var granted by remember { mutableStateOf(requiredGranted()) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted = requiredGranted() }
    val allPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        requiredPermissions + Manifest.permission.POST_NOTIFICATIONS
    } else {
        requiredPermissions
    }

    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(allPermissions)
    }

    if (!granted) {
        PermissionScreen(onRequest = { launcher.launch(allPermissions) })
        return
    }

    val settings by graph.settingsRepository.settings.collectAsState(initial = null)
    // saveable: складной раскрыли/сложили — открытые настройки не должны закрываться
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val onboarding = settings?.let { !it.onboardingCompleted } == true
    val scope = rememberCoroutineScope()

    // настройки удобнее крутить в портрете, стрим живёт в ландшафте (манифест: sensorLandscape).
    // Единственное место, которое просит поворот — экран сам его больше не лочит, иначе при переходе
    // между режимами был виден рывок туда-сюда.
    LaunchedEffect(showSettings, onboarding) {
        (context as? Activity)?.requestedOrientation = if (showSettings || onboarding) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    LaunchedEffect(autostart) {
        if (autostart && !graph.streamController.isSessionActive) {
            graph.streamController.start()
        }
    }

    val twitchAuth by graph.twitchChat.session.authState.collectAsState()
    val twitchStatus = when (val auth = twitchAuth) {
        // код повторного входа важнее, чем «вошёл»: его сейчас вводят
        is TwitchAuthState.LoggedIn -> auth.again?.let { stringResource(R.string.app_twitch_awaiting_code, it.userCode, it.verificationUri) }
            ?: stringResource(R.string.app_twitch_logged_in, auth.login)
        is TwitchAuthState.AwaitingCode -> stringResource(R.string.app_twitch_awaiting_code, auth.userCode, auth.verificationUri)
        is TwitchAuthState.Failed -> stringResource(R.string.app_twitch_login_failed, auth.message)
        TwitchAuthState.LoggedOut -> stringResource(R.string.app_twitch_logged_out)
    }
    // на этапе кода откроем страницу активации в браузере
    val twitchCode = twitchAuth.pendingCode
    LaunchedEffect(twitchCode) {
        if (twitchCode != null) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(twitchCode.verificationUri))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    // опрос «кто в чате» живёт, пока залогинены — канал берём из настроек, как и сам чат
    val twitchViewers by graph.twitchChat.viewers.state.collectAsState()
    LaunchedEffect(twitchAuth, settings?.chatChannel) {
        graph.twitchChat.viewers.setActive(twitchAuth is TwitchAuthState.LoggedIn, settings?.chatChannel.orEmpty())
    }

    val localNetwork = rememberLocalNetworkAccess()
    // открыли приложение или только что пустили в домашнюю сеть — пора узнать, нет ли новых мемов
    LifecycleStartEffect(graph, localNetwork.allowed) {
        graph.refreshMemes()
        onStopOrDispose { }
    }
    LifecycleStartEffect(graph) {
        graph.rewardDesk.onScreen(true)
        onStopOrDispose { graph.rewardDesk.onScreen(false) }
    }
    val memes = rememberMemesPart(graph, twitchAuth)
    val telemetry = remember(localNetwork) { TelemetryControlWithLocalNetwork(graph.telemetry, localNetwork) }
    val currentSettings = settings
    if (currentSettings != null && !currentSettings.onboardingCompleted) {
        // первый запуск — сразу настройки в режиме новичка, отдельный визард не нужен
        SettingsScreen(
            initial = currentSettings.copy(expertMode = false),
            onSave = { new -> scope.launch { graph.settingsRepository.save(new.copy(onboardingCompleted = true)) } },
            onBack = {},
            twitchLoggedIn = twitchAuth is TwitchAuthState.LoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            onFetchTwitchStreamKey = { graph.twitchChat.session.streamKey() },
            sessionLog = graph.sessionLog,
            telemetry = telemetry,
        )
    } else if (showSettings && currentSettings != null) {
        SettingsScreen(
            initial = currentSettings,
            onSave = { new ->
                scope.launch { graph.settingsRepository.save(new) }
                showSettings = false
            },
            onBack = { showSettings = false },
            twitchLoggedIn = twitchAuth is TwitchAuthState.LoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            onFetchTwitchStreamKey = { graph.twitchChat.session.streamKey() },
            sessionLog = graph.sessionLog,
            telemetry = telemetry,
        )
    } else {
        StreamOverLockScreen(graph.streamController)
        val serverTrouble by graph.serverTroubles.trouble.collectAsState()
        val phase by graph.streamController.phase.collectAsState()
        LocalNetworkGate(
            localNetwork,
            wanted = currentSettings?.usesLocalNetwork == true,
            needed = currentSettings?.needsLocalNetwork == true,
            blocked = serverTrouble == ServerTrouble.NO_LOCAL_ACCESS,
            onAir = phase != StreamPhase.Idle,
        )
        StreamScreen(
            controller = graph.streamController,
            linkWatch = graph.linkWatch,
            settings = currentSettings,
            onOpenSettings = { showSettings = true },
            onUpdateSettings = { new -> scope.launch { graph.settingsRepository.save(new) } },
            thermalMonitor = graph.thermalMonitor,
            mitigations = graph.thermalMitigations,
            obsController = graph.obsController,
            chatController = graph.chatController,
            overlayCompositor = graph.overlayCompositor,
            stepsCounter = graph.stepsCounter,
            stepsOverlay = graph.stepsOverlay,
            twitchStatus = twitchStatus,
            twitchLoggedIn = twitchAuth is TwitchAuthState.LoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            twitchViewerCount = twitchViewers?.total,
            twitchViewerNames = twitchViewers?.names ?: emptyList(),
            cameraHost = AndroidCameraHost,
            serverTrouble = serverTrouble,
            memes = memes,
        )
    }
}

@Composable
private fun rememberMemesPart(graph: AppGraph, auth: TwitchAuthState): MemesPart {
    val access by graph.twitchChat.rewards.access.collectAsState()
    val code = auth.pendingCode?.userCode
    val failed = auth is TwitchAuthState.Failed || auth is TwitchAuthState.LoggedIn && auth.againFailed
    return remember(graph, access, code, failed) {
        MemesPart(
            controller = graph.memes,
            rewards = graph.rewardDesk,
            login = when (access) {
                RewardsAccess.LOGGED_OUT -> MemesLogin.LOGGED_OUT
                RewardsAccess.NEEDS_LOGIN -> MemesLogin.NEEDS_LOGIN
                RewardsAccess.READY -> MemesLogin.READY
            },
            code = code,
            loginFailed = failed,
            onRefresh = graph::refreshMemes,
        )
    }
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_permission_rationale))
            Button(onClick = onRequest, shape = ButtonShape) {
                Text(stringResource(R.string.app_permission_grant_button))
            }
        }
    }
}
