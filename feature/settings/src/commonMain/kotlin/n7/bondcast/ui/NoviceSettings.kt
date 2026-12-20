package n7.bondcast.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.settings.forAir
import n7.bondcast.ui.components.DiscordField
import n7.bondcast.ui.components.DiscordHint
import n7.bondcast.ui.components.DiscordSegment
import n7.bondcast.ui.components.SectionLabel
import n7.bondcast.ui.components.SettingsCard
import n7.bondcast.ui.street.StreetShape
import n7.bondcast.ui.street.streetButton
import n7.bondcast.ui.street.streetClickable
import n7.bondcast.ui.street.upper
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Настройки новичка: куда стримить, под каким именем и отправлять ли данные. Числа решает приложение. */
@Composable
internal fun NoviceSettings(
    form: SettingsForm,
    savedPassword: String,
    telemetry: TelemetryControl?,
    onScan: () -> Unit,
    twitch: @Composable () -> Unit,
) {
    SectionLabel(stringResource(Res.string.onboarding_section_destination))
    SettingsCard {
        Box(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = if (form.twitchDirect) 4.dp else 12.dp)) {
            DestinationSegment(form)
        }
        if (form.twitchDirect) twitch() else OwnServer(form, telemetry, onScan)
    }

    if (!form.twitchDirect) {
        SectionLabel(stringResource(Res.string.settings_stream_name_label))
        SettingsCard {
            DiscordField(
                label = stringResource(Res.string.settings_stream_name_text),
                value = form.streamName,
                onValueChange = { form.streamName = it },
                isError = form.streamName.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (telemetry != null) {
            SectionLabel(stringResource(Res.string.settings_section_telemetry))
            NoviceTelemetryCard(telemetry, form, savedPassword)
        }
    }
    // числа «Эксперта» целы, но эфир идёт не с ними: молчать об этом нельзя
    val saved = form.build()
    if (saved.forAir() != saved) {
        Spacer(Modifier.padding(top = 8.dp))
        DiscordHint(stringResource(Res.string.settings_novice_auto_hint))
    }
}

@Composable
internal fun DestinationSegment(form: SettingsForm) {
    DiscordSegment(
        options = listOf(
            stringResource(Res.string.settings_destination_own_server),
            stringResource(Res.string.settings_destination_twitch_direct),
        ),
        selectedIndex = if (form.twitchDirect) 1 else 0,
        onSelect = { form.twitchDirect = it == 1 },
    )
}

@Composable
private fun OwnServer(form: SettingsForm, telemetry: TelemetryControl?, onScan: () -> Unit) {
    var manual by rememberSaveable { mutableStateOf(false) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ServerSummaryRow(form.build(), telemetry, onRetryVisible = { retry = it })
        ScanButton(onScan)
    }
    if (manual) {
        Row {
            DiscordField(
                label = stringResource(Res.string.settings_host_short_label),
                value = form.host,
                onValueChange = { form.host = it },
                keyboardType = KeyboardType.Decimal,
                isError = form.hostErased,
                placeholder = HOST_EXAMPLE,
                modifier = Modifier.weight(2f),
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
    }
    // вторую сеть включает код из панели: у чужого сервера по голому адресу бондинга может и не быть, и включать его вслепую
    // нельзя — эфир не выйдет вовсе
    if (!form.bonding && (manual || form.host.isNotBlank())) DiscordHint(stringResource(Res.string.settings_one_network_hint))
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        retry?.let { Link(stringResource(Res.string.server_check_again), it) }
        if (!manual) Link(stringResource(Res.string.settings_manual_address)) { manual = true }
    }
}

@Composable
private fun ScanButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .streetClickable(BigShape, onClick = onClick)
            .background(DiscordColors.accent)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.cam), contentDescription = null, tint = DiscordColors.onAccent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(Res.string.settings_scan_qr_button).upper(), color = DiscordColors.onAccent, style = streetButton.copy(fontSize = 15.sp))
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = 44.dp).streetClickable(StreetShape, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = DiscordColors.link, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

/** Написать автору — одинаково у новичка и эксперта. */
@Composable
internal fun FeedbackCard(onClick: () -> Unit) {
    SectionLabel(stringResource(Res.string.settings_feedback_title))
    SettingsCard {
        Box(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .streetClickable(BigShape, onClick = onClick)
                .border(2.dp, DiscordColors.iconBorder, BigShape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(Res.string.settings_feedback_open_button).upper(),
                color = DiscordColors.textPrimary,
                style = streetButton.copy(fontSize = 14.sp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Как выглядит адрес: сервер чаще всего стоит дома. */
internal const val HOST_EXAMPLE = "192.168.1.10"
private val BigShape = RoundedCornerShape(10.dp)
