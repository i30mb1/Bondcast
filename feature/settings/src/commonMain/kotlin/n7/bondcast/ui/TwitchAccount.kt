package n7.bondcast.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import n7.bondcast.ui.components.DiscordField
import n7.bondcast.ui.components.RowDivider
import n7.bondcast.ui.components.StatusDot
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Аккаунт и ключ Twitch — одинаково у новичка и эксперта. */
@Composable
internal fun TwitchAccount(
    form: SettingsForm,
    loggedIn: Boolean,
    onLogin: (() -> Unit)?,
    onLogout: (() -> Unit)?,
    onFetchKey: (suspend () -> String?)?,
) {
    var fetching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val relogin = stringResource(Res.string.settings_twitch_fetch_error_relogin)
    val loginFirst = stringResource(Res.string.settings_twitch_fetch_error_login_first)

    fun fetchKey() {
        if (onFetchKey == null || fetching) return
        error = null
        fetching = true
        scope.launch {
            val key = runCatching { onFetchKey() }.getOrNull()
            fetching = false
            if (key.isNullOrBlank()) error = if (loggedIn) relogin else loginFirst else form.twitchStreamKey = key
        }
    }

    // ключ тянем сам, как только человек вошёл — ручная кнопка нужна только если это не сработало
    LaunchedEffect(loggedIn) {
        if (loggedIn && form.twitchStreamKey.isBlank()) fetchKey()
    }

    if (onLogin != null && onLogout != null) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(if (loggedIn) DiscordColors.green else DiscordColors.textMuted)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(if (loggedIn) Res.string.settings_twitch_connected else Res.string.settings_twitch_not_connected),
                color = DiscordColors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Link(stringResource(if (loggedIn) Res.string.settings_twitch_logout_button else Res.string.settings_twitch_login_button)) {
                if (loggedIn) onLogout() else onLogin()
            }
        }
    }
    // новичку ключ показывать незачем — при входе он подтягивается сам; руками лезть приходится, только если аккаунта нет или
    // подтянуть не вышло. Начал набирать — поле остаётся: иначе оно исчезало бы на первой же букве
    var typing by remember { mutableStateOf(false) }
    if (!form.expertMode && !typing && (form.twitchStreamKey.isNotBlank() || fetching)) return
    RowDivider()
    DiscordField(
        label = stringResource(Res.string.settings_twitch_stream_key_label),
        value = form.twitchStreamKey,
        onValueChange = {
            typing = true
            form.twitchStreamKey = it
            error = null
        },
        isError = form.twitchStreamKey.isBlank(),
        modifier = Modifier.fillMaxWidth(),
        info = stringResource(Res.string.settings_twitch_stream_key_info),
        trailingIcon = if (onFetchKey == null) null else ({
            Box(
                modifier = Modifier.size(28.dp).clip(ButtonShape).clickable(enabled = !fetching, onClick = { fetchKey() }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.refresh),
                    contentDescription = stringResource(
                        if (fetching) Res.string.settings_twitch_fetch_key_button_loading else Res.string.settings_twitch_fetch_key_button,
                    ),
                    tint = if (fetching) DiscordColors.textMuted else DiscordColors.link,
                    modifier = Modifier.size(18.dp),
                )
            }
        }),
    )
    error?.let {
        Text(
            text = it,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}
