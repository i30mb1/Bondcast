package n7.bondcast.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import n7.bondcast.ButtonShape
import n7.bondcast.DiscordColors
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TELEMETRY_PORT
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.ui.components.DiscordField
import n7.bondcast.ui.components.DiscordHint
import n7.bondcast.ui.components.DiscordSwitchRow
import n7.bondcast.ui.components.RowDivider
import n7.bondcast.ui.components.SettingsCard
import org.jetbrains.compose.resources.stringResource

/**
 * Данные об эфире: переключатель, пароль и проверка. Адрес не спрашиваем — данные идут туда же,
 * куда стрим.
 *
 * @param settings то, что сейчас набрано на экране.
 * @param savedPassword пароль, с которым отправка работает сейчас.
 */
@Composable
internal fun TelemetryCard(
    control: TelemetryControl,
    settings: StreamSettings,
    savedPassword: String,
    onEnabledChange: (Boolean) -> Unit,
    onPasswordChange: (String) -> Unit,
) {
    val address = settings.telemetryAddress
    val password = settings.telemetryPassword
    val status by control.status.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember(address, password) { mutableStateOf(false) }
    // ключи: сменили адрес или пароль — прежний результат больше не про них
    var result by remember(address, password) { mutableStateOf<TelemetryCheck?>(null) }

    SettingsCard {
        DiscordSwitchRow(
            label = stringResource(Res.string.settings_telemetry_label),
            checked = settings.telemetryEnabled && !settings.twitchDirectEnabled,
            onCheckedChange = onEnabledChange,
            enabled = !settings.twitchDirectEnabled,
        )
        if (settings.twitchDirectEnabled) {
            DiscordHint(stringResource(Res.string.settings_telemetry_twitch))
            return@SettingsCard
        }
        DiscordHint(stringResource(Res.string.settings_telemetry_hint))
        if (!settings.telemetryEnabled) return@SettingsCard
        RowDivider()
        DiscordField(
            label = stringResource(Res.string.settings_telemetry_password_label),
            value = password,
            onValueChange = onPasswordChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = stringResource(Res.string.settings_telemetry_password_placeholder),
            info = stringResource(Res.string.settings_telemetry_password_info),
            secret = true,
        )
        val ready = address != null && password.isNotEmpty() && !checking
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val wrong = stringResource(Res.string.settings_telemetry_wrong_password)
            val (text, color) = when {
                checking -> stringResource(Res.string.settings_telemetry_checking) to DiscordColors.textSecondary
                result == TelemetryCheck.OK -> stringResource(Res.string.settings_telemetry_ok) to DiscordColors.green
                result == TelemetryCheck.WRONG_PASSWORD -> wrong to MaterialTheme.colorScheme.error
                result == TelemetryCheck.NO_ANSWER ->
                    stringResource(Res.string.settings_telemetry_no_answer, address?.port ?: TELEMETRY_PORT) to
                        MaterialTheme.colorScheme.error
                result == TelemetryCheck.NO_LOCAL_ACCESS ->
                    stringResource(Res.string.settings_telemetry_no_local_access) to MaterialTheme.colorScheme.error
                result == TelemetryCheck.UNEXPECTED ->
                    stringResource(Res.string.settings_telemetry_unexpected) to MaterialTheme.colorScheme.error
                // не проверяли — говорим, как дела у отправки
                password.isEmpty() -> stringResource(Res.string.settings_telemetry_no_password) to DiscordColors.textSecondary
                status.wrongPassword && password == savedPassword -> wrong to MaterialTheme.colorScheme.error
                status.pendingBytes > 0 ->
                    stringResource(Res.string.settings_telemetry_pending, ((status.pendingBytes + 1023) / 1024).toInt()) to
                        DiscordColors.textSecondary
                status.delivered -> stringResource(Res.string.settings_telemetry_sent) to DiscordColors.textSecondary
                else -> "" to DiscordColors.textSecondary
            }
            Text(
                text = text,
                color = color,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(Res.string.settings_telemetry_check_button),
                color = if (ready) DiscordColors.link else DiscordColors.textMuted,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(ButtonShape)
                    .clickable(enabled = ready) {
                        scope.launch {
                            checking = true
                            result = null
                            result = control.check(settings)
                            checking = false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** Тот же переключатель без пароля и кнопки проверки: пароль новичок приносит QR-кодом, а связь с сервером проверена выше. */
@Composable
internal fun NoviceTelemetryCard(control: TelemetryControl, form: SettingsForm, savedPassword: String) {
    val status by control.status.collectAsState()
    val password = form.telemetryPassword.trim()
    SettingsCard {
        DiscordSwitchRow(
            label = stringResource(Res.string.settings_telemetry_label),
            checked = form.telemetryEnabled,
            onCheckedChange = { form.telemetryEnabled = it },
            description = stringResource(Res.string.settings_telemetry_novice_text),
        )
        if (!form.telemetryEnabled) return@SettingsCard
        when {
            password.isEmpty() -> DiscordHint(stringResource(Res.string.settings_telemetry_no_password))
            status.wrongPassword && password == savedPassword -> DiscordHint(stringResource(Res.string.settings_telemetry_wrong_password))
        }
    }
}
