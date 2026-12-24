package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import n7.bondcast.feature.chat.impl.generated.resources.*
import n7.bondcast.settings.StreamSettings
import n7.bondcast.ui.street.StreetChip
import org.jetbrains.compose.resources.stringResource

/**
 * Чей чат показывать: свой или другого канала. До входа на месте своего — вход: без него Twitch не отдаёт ни того ни другого.
 *
 * @param onType набрать имя канала: ещё не вписан или нажали на уже выбранный
 */
@Composable
internal fun ChatSourceRow(
    settings: StreamSettings,
    onUpdate: (StreamSettings) -> Unit,
    loggedIn: Boolean,
    onLogin: () -> Unit,
    onType: () -> Unit,
) {
    val other = settings.chatOtherChannel
    val othersChat = settings.chatChannel.isNotBlank()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (loggedIn) {
            StreetChip(stringResource(Res.string.chat_panel_own_button), selected = !othersChat, Modifier.weight(1f)) { onUpdate(settings.withOwnChat()) }
        } else {
            StreetChip(stringResource(Res.string.chat_panel_twitch_login_button), selected = true, Modifier.weight(1f), onClick = onLogin)
        }
        StreetChip(
            text = other.ifBlank { stringResource(Res.string.chat_panel_other_button) },
            selected = loggedIn && othersChat,
            modifier = Modifier.weight(1f),
        ) { if (other.isBlank() || othersChat) onType() else onUpdate(settings.withOtherChat(other)) }
    }
}

/** Выбрал чат — значит, хочет его видеть: отдельно включать показ не нужно. */
internal fun StreamSettings.withOwnChat(): StreamSettings = copy(chatChannel = "", chatEnabled = true)

/** @param typed имя канала, с «@» или ссылка на него; пусто — снова свой чат, а чужой забыть. */
internal fun StreamSettings.withOtherChat(typed: String): StreamSettings {
    val name = typed.trim().substringBefore('?').trimEnd('/').substringAfterLast('/').removePrefix("@").lowercase()
    return if (name.isEmpty()) withOwnChat().copy(chatOtherChannel = "") else copy(chatChannel = name, chatOtherChannel = name, chatEnabled = true)
}
