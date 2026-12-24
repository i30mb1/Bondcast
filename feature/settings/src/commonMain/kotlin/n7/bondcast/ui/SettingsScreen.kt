package n7.bondcast.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.logging.SessionLog
import n7.bondcast.settings.MissingDestination
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.settings.missingDestination
import n7.bondcast.ui.components.DiscordSegment
import n7.bondcast.ui.components.DiscordTopBar
import org.jetbrains.compose.resources.stringResource

@Composable
public fun SettingsScreen(
    initial: StreamSettings,
    onSave: (StreamSettings) -> Unit,
    onBack: () -> Unit,
    twitchLoggedIn: Boolean = false,
    onTwitchLogin: (() -> Unit)? = null,
    onTwitchLogout: (() -> Unit)? = null,
    onFetchTwitchStreamKey: (suspend () -> String?)? = null,
    /** Лог сеанса для вложения в письмо с пожеланием; null — приложить нечего. */
    sessionLog: SessionLog? = null,
    /** Отправка данных об эфире; null — этого раздела нет. */
    telemetry: TelemetryControl? = null,
) {
    val form = rememberSettingsForm(initial)
    var showScanner by rememberSaveable { mutableStateOf(false) }
    var showFeedback by rememberSaveable { mutableStateOf(false) }
    val toast = rememberToast()
    val qrUnrecognized = stringResource(Res.string.settings_qr_unrecognized)

    if (showScanner) {
        QrScannerScreen(
            onResult = { code ->
                if (!form.apply(code)) toast(qrUnrecognized)
                showScanner = false
            },
            onBack = { showScanner = false },
            expert = form.expertMode,
        )
        return
    }
    if (showFeedback) {
        // диагностика в письме — по тому, что сейчас на экране
        FeedbackScreen(settings = form.build(), sessionLog = sessionLog, onBack = { showFeedback = false })
        return
    }

    val twitchLoginNeeded = stringResource(Res.string.settings_twitch_login_needed)
    fun saveAndBack() {
        val saved = form.build(now = initial)
        if (saved.missingDestination == MissingDestination.TWITCH_KEY) toast(twitchLoginNeeded)
        onSave(saved)
        onBack()
    }
    BackHandler(onBack = ::saveAndBack)

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // раскрытый складной и планшет: колонка шириной с большой телефон по центру, а не строки через весь экран
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 640.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            DiscordTopBar(
                title = stringResource(Res.string.settings_title),
                onBack = ::saveAndBack,
                trailing = {
                    DiscordSegment(
                        options = listOf(stringResource(Res.string.settings_mode_novice), stringResource(Res.string.settings_mode_expert)),
                        selectedIndex = if (form.expertMode) 1 else 0,
                        onSelect = { form.expertMode = it == 1 },
                        fill = false,
                    )
                },
            )
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val twitch = @Composable { TwitchAccount(form, twitchLoggedIn, onTwitchLogin, onTwitchLogout, onFetchTwitchStreamKey) }
                val scan = { showScanner = true }
                if (form.expertMode) {
                    ExpertSettings(form, initial.telemetryPassword, telemetry, scan, twitch)
                } else {
                    NoviceSettings(form, initial.telemetryPassword, telemetry, scan, twitch)
                }
                FeedbackCard { showFeedback = true }
                PrivacyLink()
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
