package n7.bondcast.ios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.launch
import n7.bondcast.AppTheme
import n7.bondcast.camerax.TopTo
import n7.bondcast.ButtonShape
import n7.bondcast.chat.twitch.TwitchAuthState
import n7.bondcast.chat.twitch.pendingCode
import n7.bondcast.ios.generated.resources.Res
import n7.bondcast.ios.generated.resources.app_permission_grant_button
import n7.bondcast.ios.generated.resources.app_permission_settings_button
import n7.bondcast.ios.generated.resources.app_permission_rationale
import n7.bondcast.ios.generated.resources.app_twitch_awaiting_code
import n7.bondcast.ios.generated.resources.app_twitch_logged_in
import n7.bondcast.ios.generated.resources.app_twitch_logged_out
import n7.bondcast.ios.generated.resources.app_twitch_login_failed
import n7.bondcast.ui.SettingsScreen
import n7.bondcast.ui.ShowDonationsToPanel
import n7.bondcast.ui.StreamScreen
import n7.bondcast.ui.rememberMemesPart
import n7.bondcast.ui.rememberVotingPart
import org.jetbrains.compose.resources.stringResource
import platform.UIKit.UIInterfaceOrientationMask
import platform.UIKit.UIViewController

/**
 * Приложение целиком для Swift: граф, корневой экран и запуск.
 *
 * Живёт в Kotlin, а не в Swift: иначе переходы между экранами пришлось бы пересказывать заново
 * и следить, чтобы они не разошлись с Android. Swift только создаёт [MediaBridge] и показывает
 * [viewController].
 */
public object BondcastApp {

    private var container: AppContainer? = null

    /** Зовётся из `didFinishLaunching`, до [viewController]. */
    public fun onLaunch(bridge: MediaBridge) {
        if (container != null) return
        container = AppContainer(bridge)
        ScreenOrientation.start { top -> bridge.setFrameTop(toRight = top == TopTo.RIGHT) }
    }

    public fun viewController(): UIViewController {
        val graph = requireNotNull(container) { "onLaunch не вызван" }
        return ComposeUIViewController {
            AppTheme { App(graph) }
        }
    }

    /** Для `supportedInterfaceOrientationsFor`: какой экран открыт, знает только общий код. */
    public fun supportedOrientations(): UIInterfaceOrientationMask = ScreenOrientation.supported

    /** Приложение закрывают совсем: на iOS эфир без него не живёт, поэтому закрываем и идущий. */
    public fun onTerminate() {
        container?.streamController?.close()
    }
}

@Composable
private fun App(graph: AppContainer) {
    var granted by remember { mutableStateOf(MediaPermissions.granted()) }
    // отказ не меняет granted, поэтому запоминаем его отдельно: иначе кнопка осталась бы «Продолжить»
    var denied by remember { mutableStateOf(MediaPermissions.denied()) }
    val askMedia = suspend {
        granted = MediaPermissions.request()
        denied = MediaPermissions.denied()
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!granted) askMedia()
    }
    val settings by graph.settingsRepository.settings.collectAsState(initial = null)
    // saveable: поворот и смена размера окна на iPad не должны закрывать настройки
    var showSettings by rememberSaveable { mutableStateOf(false) }

    // Единственное место, которое просит поворот, как и на Android. Стоит до экрана разрешений:
    // он встаёт сразу так, как экран за ним, — на первом запуске вертикально, иначе горизонтально.
    val portrait = settings?.let { showSettings || !it.onboardingCompleted }
    LaunchedEffect(portrait) { if (portrait != null) ScreenOrientation.request(portrait) }
    val landscapeWindow = LocalWindowInfo.current.containerSize.let { it.width > it.height }
    LaunchedEffect(landscapeWindow, portrait) { if (landscapeWindow && portrait == false) ScreenOrientation.onLandscape() }

    if (!granted) {
        PermissionScreen(denied, onRequest = { scope.launch { askMedia() } })
        return
    }

    val twitchAuth by graph.twitchChat.session.authState.collectAsState()
    val twitchStatus = when (val auth = twitchAuth) {
        // код повторного входа важнее, чем «вошёл»: его сейчас вводят
        is TwitchAuthState.LoggedIn -> auth.again?.let { stringResource(Res.string.app_twitch_awaiting_code, it.userCode, it.verificationUri) }
            ?: stringResource(Res.string.app_twitch_logged_in, auth.login)
        is TwitchAuthState.AwaitingCode -> stringResource(Res.string.app_twitch_awaiting_code, auth.userCode, auth.verificationUri)
        is TwitchAuthState.Failed -> stringResource(Res.string.app_twitch_login_failed, auth.message)
        TwitchAuthState.LoggedOut -> stringResource(Res.string.app_twitch_logged_out)
    }
    // вход в Twitch — по коду устройства: страницу активации открываем в Safari, код на экране
    val uriHandler = LocalUriHandler.current
    // ждать кода можно и не выходя: мемам нужны новые права, а чат тем временем работает
    val twitchCode = twitchAuth.pendingCode
    SideEffect(twitchCode) { twitchCode?.let { runCatching { uriHandler.openUri(it.verificationUri) } } }

    val twitchViewers by graph.twitchChat.viewers.state.collectAsState()
    SideEffect(twitchAuth, settings?.chatChannel) {
        graph.twitchChat.viewers.setActive(twitchAuth is TwitchAuthState.LoggedIn, settings?.chatChannel.orEmpty())
    }

    val memes = rememberMemesPart(graph.memes, twitchAuth)
    val voting = rememberVotingPart(graph.twitchChat.voting, twitchAuth)
    ShowDonationsToPanel(graph.donationsPart)
    val current = settings
    val twitchLoggedIn = twitchAuth is TwitchAuthState.LoggedIn
    if (current != null && !current.onboardingCompleted) {
        // первый запуск — сразу настройки в режиме новичка, как на Android
        SettingsScreen(
            initial = current.copy(expertMode = false),
            onSave = { new -> scope.launch { graph.settingsRepository.save(new.copy(onboardingCompleted = true)) } },
            onBack = {},
            twitchLoggedIn = twitchLoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            onFetchTwitchStreamKey = { graph.twitchChat.session.streamKey() },
            sessionLog = graph.sessionLog,
            telemetry = graph.telemetry,
        )
    } else if (showSettings && current != null) {
        SettingsScreen(
            initial = current,
            onSave = { new ->
                scope.launch { graph.settingsRepository.save(new) }
                showSettings = false
            },
            onBack = { showSettings = false },
            twitchLoggedIn = twitchLoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            onFetchTwitchStreamKey = { graph.twitchChat.session.streamKey() },
            sessionLog = graph.sessionLog,
            telemetry = graph.telemetry,
        )
    } else {
        val serverTrouble by graph.serverTroubles.trouble.collectAsState()
        StreamScreen(
            controller = graph.streamController,
            linkWatch = graph.linkWatch,
            settings = current,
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
            twitchLoggedIn = twitchLoggedIn,
            onTwitchLogin = { graph.twitchChat.session.startDeviceLogin() },
            onTwitchLogout = { graph.twitchChat.session.logout() },
            twitchViewerCount = twitchViewers?.total,
            twitchViewerNames = twitchViewers?.names ?: emptyList(),
            cameraHost = graph.cameraHost,
            serverTrouble = serverTrouble,
            memes = memes,
            voting = voting,
            donations = graph.donationsPart,
        )
    }
}

@Composable
private fun PermissionScreen(denied: Boolean, onRequest: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(Res.string.app_permission_rationale))
            Button(
                onClick = {
                    // iOS спрашивает один раз: после отказа помогут только Настройки системы
                    if (denied) uriHandler.openUri(MediaPermissions.SETTINGS_URL) else onRequest()
                },
                shape = ButtonShape,
            ) {
                Text(stringResource(if (denied) Res.string.app_permission_settings_button else Res.string.app_permission_grant_button))
            }
        }
    }
}
