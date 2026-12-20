package n7.bondcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import n7.bondcast.DiscordColors
import n7.bondcast.feature.chat.impl.generated.resources.*
import n7.bondcast.settings.StreamSettings
import n7.bondcast.ui.fullScreenDialogProperties
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.StreetRowLabel
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.StreetStepperRow
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.streetLabel
import org.jetbrains.compose.resources.stringResource

/**
 * Чат: меняется сразу, прямо в эфире. Новичку — вход, показывать ли, чей и какого размера; остальное эксперту.
 *
 * Пишет в [StreamSettings] через [onUpdate]. Ввод канала — окошком над клавиатурой.
 */
@Composable
public fun ChatPanel(
    settings: StreamSettings,
    onUpdate: (StreamSettings) -> Unit,
    twitchStatus: String,
    twitchLoggedIn: Boolean,
    onTwitchLogin: () -> Unit,
    onTwitchLogout: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var channelDialog by rememberSaveable { mutableStateOf(false) }

    StreetPanelScaffold(title = stringResource(Res.string.chat_panel_title), onClose = onClose, modifier = modifier) {
        Text(text = twitchStatus, color = DiscordColors.textSecondary, style = streetBody)
        if (!twitchLoggedIn) {
            StreetChip(
                text = stringResource(Res.string.chat_panel_twitch_login_button),
                selected = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = onTwitchLogin,
            )
        }
        StreetSwitchRow(stringResource(Res.string.chat_panel_show_chat_label), settings.chatEnabled, { onUpdate(settings.copy(chatEnabled = it)) })
        ChannelRow(settings.chatChannel) { channelDialog = true }
        StreetStepperRow(
            label = stringResource(Res.string.chat_panel_font_size_label),
            value = settings.chatFontSizeSp.toString(),
            onLess = { onUpdate(settings.copy(chatFontSizeSp = settings.chatFontSizeSp - 1)) },
            onMore = { onUpdate(settings.copy(chatFontSizeSp = settings.chatFontSizeSp + 1)) },
            lessEnabled = settings.chatFontSizeSp > 10,
            moreEnabled = settings.chatFontSizeSp < 40,
        )
        if (settings.expertMode) ExpertRows(settings, onUpdate)
        if (twitchLoggedIn) {
            StreetChip(
                text = stringResource(Res.string.chat_panel_twitch_logout_button),
                selected = false,
                modifier = Modifier.fillMaxWidth(),
                onClick = onTwitchLogout,
            )
        }
    }

    if (channelDialog) {
        ChannelDialog(
            initial = settings.chatChannel,
            onConfirm = {
                onUpdate(settings.copy(chatChannel = it))
                channelDialog = false
            },
            onDismiss = { channelDialog = false },
        )
    }
}

@Composable
private fun ExpertRows(settings: StreamSettings, onUpdate: (StreamSettings) -> Unit) {
    StreetSwitchRow(stringResource(Res.string.chat_panel_nicknames_label), settings.chatShowNicknames, { onUpdate(settings.copy(chatShowNicknames = it)) })
    StreetSwitchRow(stringResource(Res.string.chat_panel_badges_label), settings.chatShowBadges, { onUpdate(settings.copy(chatShowBadges = it)) })
    StreetSwitchRow(stringResource(Res.string.chat_panel_hide_commands_label), settings.chatHideCommands, { onUpdate(settings.copy(chatHideCommands = it)) })
    StreetStepperRow(
        label = stringResource(Res.string.chat_panel_opacity_label),
        value = "${settings.chatOpacityPercent}%",
        onLess = { onUpdate(settings.copy(chatOpacityPercent = (settings.chatOpacityPercent - 5).coerceAtLeast(0))) },
        onMore = { onUpdate(settings.copy(chatOpacityPercent = (settings.chatOpacityPercent + 5).coerceAtMost(100))) },
    )
    StreetStepperRow(
        label = stringResource(Res.string.chat_panel_message_limit_label),
        value = settings.chatMessageLimit.toString(),
        onLess = { onUpdate(settings.copy(chatMessageLimit = (settings.chatMessageLimit - 5).coerceAtLeast(5))) },
        onMore = { onUpdate(settings.copy(chatMessageLimit = (settings.chatMessageLimit + 5).coerceAtMost(200))) },
    )
    StreetSwitchRow(stringResource(Res.string.chat_panel_fade_top_label), settings.chatFadeTopEnabled, { onUpdate(settings.copy(chatFadeTopEnabled = it)) })
    StreetSwitchRow(stringResource(Res.string.chat_panel_auto_erase_label), settings.chatAutoEraseEnabled, { onUpdate(settings.copy(chatAutoEraseEnabled = it)) })
}

@Composable
private fun ChannelRow(channel: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .streetClickable(StreetShape, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StreetRowLabel(stringResource(Res.string.chat_panel_channel_label), Modifier.weight(1f))
        Text(
            text = channel.ifBlank { stringResource(Res.string.chat_panel_channel_own_label) },
            color = DiscordColors.textSecondary,
            style = streetBody,
        )
    }
}

// компактное окошко ввода: одна строка «Канал» + поле, поднято над клавиатурой (imePadding)
@Composable
private fun ChannelDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = fullScreenDialogProperties(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DiscordColors.panel)
                    .border(2.dp, DiscordColors.iconBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(text = stringResource(Res.string.chat_panel_channel_dialog_title), color = DiscordColors.textPrimary, style = streetLabel)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DiscordColors.inputBackground)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (text.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.chat_panel_channel_dialog_hint),
                                color = DiscordColors.textMuted,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = DiscordColors.textPrimary),
                            cursorBrush = SolidColor(DiscordColors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { onConfirm(text.trim()) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus),
                        )
                    }
                    // крестик — очистить поле одним тапом
                    if (text.isNotEmpty()) {
                        val clear = stringResource(Res.string.chat_panel_channel_clear)
                        Text(
                            text = "✕",
                            color = DiscordColors.textSecondary,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .streetClickable(StreetShape) { text = "" }
                                .semantics { contentDescription = clear }
                                .padding(horizontal = 10.dp),
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
