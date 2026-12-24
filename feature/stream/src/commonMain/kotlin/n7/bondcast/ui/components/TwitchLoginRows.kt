package n7.bondcast.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource

/** Вход в Twitch там, где без него не обойтись. Вошли с нужным правом — ничего не показывает. */
@Composable
internal fun TwitchLoginRows(login: TwitchAccess, code: String?, failed: Boolean, onLogin: () -> Unit) {
    if (code != null) {
        Note(stringResource(Res.string.twitch_login_code, code))
        StreetOutlineButton(stringResource(Res.string.twitch_login_open), ButtonPlace, onClick = onLogin)
        return
    }
    if (login == TwitchAccess.READY) return
    when {
        failed -> Note(stringResource(Res.string.twitch_login_failed), DiscordColors.yellow)
        login == TwitchAccess.NEEDS_LOGIN -> Note(stringResource(Res.string.twitch_login_again_hint), DiscordColors.yellow)
    }
    StreetOutlineButton(stringResource(Res.string.twitch_login), ButtonPlace, strong = true, onClick = onLogin)
}

@Composable
internal fun Note(text: String, color: Color = DiscordColors.textSecondary) {
    Text(text, color = color, style = streetBody, modifier = Modifier.padding(vertical = 4.dp))
}

/** Кнопка во всю карточку. */
internal val ButtonPlace = Modifier.fillMaxWidth().padding(vertical = 4.dp)
