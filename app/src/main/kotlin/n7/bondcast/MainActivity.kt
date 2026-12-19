package n7.bondcast

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.camerax.AndroidCameraHost
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.needsLocalNetwork
import n7.bondcast.settings.usesLocalNetwork
import n7.bondcast.ui.SettingsScreen
import n7.bondcast.ui.StreamScreen

internal class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = appGraph()
        val launchIntent = intent
        val autostart = launchIntent?.getBooleanExtra(EXTRA_AUTOSTART, false) == true
        val hasSeed = launchIntent != null && hasSeedExtras(launchIntent)
        if (hasSeed && launchIntent != null) {
            lifecycleScope.launch {
                val current = graph.settingsRepository.settings.first()
                graph.settingsRepository.save(applySeedExtras(current, launchIntent))
                if (autostart) graph.streamController.start()
            }
        }
        setContent {
            AppTheme {
                App(graph = graph, autostart = autostart && !hasSeed)
            }
        }
    }

    override fun onDestroy() {
        val controller = appGraph().streamController
        if (isFinishing && !controller.isSessionActive) controller.close()
        super.onDestroy()
    }

    internal companion object {
        /** adb shell am start -n n7.bondcast/.MainActivity --ez autostart true */
        const val EXTRA_AUTOSTART: String = "autostart"

        /**
         * Отладочная заливка настроек с CLI перед autostart, например:
         * adb shell am start -n n7.bondcast/.MainActivity --ez autostart true \
         *   --ez cfg_bonding true --es cfg_srtla_host 192.168.31.133 --ei cfg_srtla_port 5000
         */
        private val SEED_KEYS = listOf(
            "cfg_host",
            "cfg_port",
            "cfg_stream_name",
            "cfg_bonding",
            "cfg_srtla_host",
            "cfg_srtla_port",
            "cfg_home_host",
            "cfg_server_password",
        )

        private fun hasSeedExtras(intent: Intent): Boolean = SEED_KEYS.any(intent::hasExtra)

        private fun applySeedExtras(current: StreamSettings, intent: Intent): StreamSettings = current.copy(
            host = intent.getStringExtra("cfg_host") ?: current.host,
            port = intent.getIntExtra("cfg_port", current.port),
            streamName = intent.getStringExtra("cfg_stream_name") ?: current.streamName,
            bondingEnabled = intent.getBooleanExtra("cfg_bonding", current.bondingEnabled),
            srtlaHost = intent.getStringExtra("cfg_srtla_host") ?: current.srtlaHost,
            srtlaPort = intent.getIntExtra("cfg_srtla_port", current.srtlaPort),
            homeHost = intent.getStringExtra("cfg_home_host") ?: current.homeHost,
            telemetryPassword = intent.getStringExtra("cfg_server_password") ?: current.telemetryPassword,
            onboardingCompleted = true,
        )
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
        is TwitchAuthState.LoggedIn -> stringResource(R.string.app_twitch_logged_in, auth.login)
        is TwitchAuthState.AwaitingCode -> stringResource(R.string.app_twitch_awaiting_code, auth.userCode, auth.verificationUri)
        is TwitchAuthState.Failed -> stringResource(R.string.app_twitch_login_failed, auth.message)
        TwitchAuthState.LoggedOut -> stringResource(R.string.app_twitch_logged_out)
    }
    // на этапе кода откроем страницу активации в браузере
    LaunchedEffect(twitchAuth) {
        val auth = twitchAuth
        if (auth is TwitchAuthState.AwaitingCode) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(auth.verificationUri))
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
        LocalNetworkGate(
            localNetwork,
            wanted = currentSettings?.usesLocalNetwork == true,
            needed = currentSettings?.needsLocalNetwork == true,
        )
        StreamScreen(
            controller = graph.streamController,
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
