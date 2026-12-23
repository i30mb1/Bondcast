package n7.bondcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import n7.bondcast.ButtonShape
import n7.bondcast.DiscordColors
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.ui.components.DiscordField
import n7.bondcast.ui.components.DiscordHint
import n7.bondcast.ui.components.DiscordSegmentedRow
import n7.bondcast.ui.components.DiscordStepperField
import n7.bondcast.ui.components.DiscordSwitchRow
import n7.bondcast.ui.components.InfoButton
import n7.bondcast.ui.components.RowDivider
import n7.bondcast.ui.components.SectionLabel
import n7.bondcast.ui.components.SettingsCard
import n7.bondcast.ui.street.streetClickable
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Все ручки: адреса, видео, пульт OBS и пароль данных. */
@Composable
internal fun ExpertSettings(
    form: SettingsForm,
    savedPassword: String,
    telemetry: TelemetryControl?,
    onScan: () -> Unit,
    twitch: @Composable () -> Unit,
) {
    SectionLabel(stringResource(Res.string.onboarding_section_destination))
    SettingsCard {
        Row(Modifier.padding(start = 16.dp, top = 16.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { DestinationSegment(form) }
            Spacer(Modifier.width(6.dp))
            InfoButton(stringResource(Res.string.settings_twitch_direct_info))
        }
        if (form.twitchDirect) {
            twitch()
            RowDivider()
            DiscordField(
                label = stringResource(Res.string.settings_ingest_url_label),
                value = form.twitchIngestUrl,
                onValueChange = { form.twitchIngestUrl = it },
                modifier = Modifier.fillMaxWidth(),
                info = stringResource(Res.string.settings_ingest_url_info),
            )
        } else {
            ServerFields(form, onScan)
        }
    }

    SectionLabel(stringResource(Res.string.settings_section_video))
    VideoCard(form)

    // пульт OBS предполагает свою машину-сервер рядом — со стримом напрямую в Twitch не сочетается
    if (!form.twitchDirect) {
        SectionLabel(stringResource(Res.string.settings_section_obs))
        ObsCard(form)
    }
    if (telemetry != null) {
        SectionLabel(stringResource(Res.string.settings_section_telemetry))
        TelemetryCard(
            control = telemetry,
            // проверяем и показываем то, что на экране, а не то, что сохранено
            settings = form.build(),
            savedPassword = savedPassword,
            onEnabledChange = { form.telemetryEnabled = it },
            onPasswordChange = { form.telemetryPassword = it },
        )
    }
}

@Composable
private fun ServerFields(form: SettingsForm, onScan: () -> Unit) {
    val scan = stringResource(Res.string.settings_scan_qr_button)
    Row {
        DiscordField(
            label = stringResource(Res.string.settings_host_label),
            value = form.host,
            onValueChange = { form.host = it },
            // не цифровая панель: у облака адрес — имя, а в русском регионе iOS вместо точки даёт запятую
            keyboardType = KeyboardType.Uri,
            isError = form.hostErased,
            placeholder = HOST_EXAMPLE,
            modifier = Modifier.weight(2f),
            info = stringResource(Res.string.settings_host_info),
            trailingIcon = {
                Box(
                    modifier = Modifier.size(28.dp).clip(ButtonShape).clickable(onClick = onScan),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(Res.drawable.cam), contentDescription = scan, tint = DiscordColors.textPrimary, modifier = Modifier.size(20.dp))
                }
            },
        )
        DiscordField(
            label = stringResource(Res.string.settings_port_label),
            value = form.activePort,
            onValueChange = { form.activePort = it },
            keyboardType = KeyboardType.Number,
            isError = !form.activePortValid,
            modifier = Modifier.weight(1f),
        )
    }
    RowDivider()
    DiscordField(
        label = stringResource(Res.string.settings_stream_name_label),
        value = form.streamName,
        onValueChange = { form.streamName = it },
        isError = form.streamName.isBlank(),
        modifier = Modifier.fillMaxWidth(),
        info = stringResource(Res.string.settings_stream_name_info),
    )
    RowDivider()
    HomeHostField(value = form.homeHost, onValueChange = { form.homeHost = it })
    RowDivider()
    DiscordSwitchRow(
        label = stringResource(Res.string.settings_bonding_label),
        checked = form.bonding,
        onCheckedChange = { form.bonding = it },
        info = stringResource(Res.string.settings_bonding_info),
    )
    RowDivider()
    DiscordField(
        label = stringResource(Res.string.settings_passphrase_label),
        value = form.passphrase,
        onValueChange = { form.passphrase = it },
        modifier = Modifier.fillMaxWidth(),
        info = stringResource(Res.string.settings_passphrase_info),
    )
    RowDivider()
    DiscordStepperField(
        label = stringResource(Res.string.settings_latency_label),
        value = form.latency,
        onValueChange = { form.latency = it },
        min = 20,
        max = 8_000,
        step = 100,
        isError = !form.latencyValid,
        info = stringResource(Res.string.settings_latency_info),
    )
}

@Composable
private fun VideoCard(form: SettingsForm) {
    // рекомендации для H.265 по гайду belabox: сложность сцены решает не меньше разрешения —
    // статичная комната прощает низкий битрейт, улица с листвой и движением просит почти вдвое больше
    val (indoor, outdoor) = when {
        form.is1080p && form.is60fps -> 6_500 to 10_000
        form.is1080p -> 4_500 to 8_000
        form.is60fps -> 3_500 to 5_500
        else -> 2_500 to 4_000
    }
    SettingsCard {
        DiscordSegmentedRow(
            label = stringResource(Res.string.settings_resolution_label),
            options = listOf("720p", "1080p"),
            selectedIndex = if (form.is1080p) 1 else 0,
            onSelect = { form.is1080p = it == 1 },
        )
        RowDivider()
        DiscordStepperField(
            label = stringResource(Res.string.settings_bitrate_label),
            value = form.bitrate,
            onValueChange = { form.bitrate = it },
            min = 500,
            max = 20_000,
            step = 100,
            isError = !form.bitrateValid,
            info = stringResource(Res.string.settings_bitrate_info),
            trailing = {
                RecommendChip(stringResource(Res.string.settings_preset_indoor, indoor), !form.bitrateAuto && form.bitrate == indoor.toString()) {
                    form.bitrate = indoor.toString()
                }
                RecommendChip(stringResource(Res.string.settings_preset_outdoor, outdoor), !form.bitrateAuto && form.bitrate == outdoor.toString()) {
                    form.bitrate = outdoor.toString()
                }
            },
        )
        when {
            // без подстройки под сеть это не потолок, а сам битрейт
            form.twitchDirect -> Unit
            form.bitrateAuto -> DiscordHint(stringResource(Res.string.settings_bitrate_auto_hint))
            else -> DiscordHint(stringResource(Res.string.settings_bitrate_auto_back), onClick = form::resetBitrate)
        }
        RowDivider()
        DiscordSegmentedRow(
            label = stringResource(Res.string.settings_fps_label),
            options = listOf("24 fps", "60 fps"),
            selectedIndex = if (form.is60fps) 1 else 0,
            onSelect = { form.is60fps = it == 1 },
        )
    }
}

@Composable
private fun ObsCard(form: SettingsForm) {
    SettingsCard {
        DiscordSwitchRow(
            label = stringResource(Res.string.settings_obs_toggle_label),
            checked = form.obsEnabled,
            onCheckedChange = { form.obsEnabled = it },
            info = stringResource(Res.string.settings_obs_info),
        )
        if (!form.obsEnabled) return@SettingsCard
        RowDivider()
        Row {
            DiscordField(
                label = stringResource(Res.string.settings_obs_port_label),
                value = form.obsPort,
                onValueChange = { form.obsPort = it },
                keyboardType = KeyboardType.Number,
                isError = !form.obsPortValid,
                modifier = Modifier.weight(1f),
            )
            DiscordField(
                label = stringResource(Res.string.settings_obs_password_label),
                value = form.obsPassword,
                onValueChange = { form.obsPassword = it },
                modifier = Modifier.weight(2f),
                info = stringResource(Res.string.settings_obs_password_info),
            )
        }
        RowDivider()
        ObsHostField(value = form.obsHost, onValueChange = { form.obsHost = it })
    }
}

@Composable
private fun RecommendChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .streetClickable(ButtonShape, onClick = onClick)
            .background(if (selected) DiscordColors.accent else DiscordColors.inputBackground)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) DiscordColors.onAccent else DiscordColors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
