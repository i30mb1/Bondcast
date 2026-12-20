package n7.bondcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.settings.generated.resources.*
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TELEMETRY_PORT
import n7.bondcast.settings.TelemetryCheck
import n7.bondcast.settings.TelemetryControl
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Что сказать новичку про его сервер. */
internal enum class ServerSummary {
    /** Адреса ещё нет. */
    NOT_SET,

    /** Адрес вписан руками: без пароля из QR-кода спросить сервер нечем. */
    UNCHECKED,
    CHECKING,
    CONNECTED,

    /** Сервер на месте, но пароль данных от другой установки. Эфиру это не мешает. */
    OLD_CODE,
    NO_ANSWER,
    NO_LOCAL_ACCESS,
    UNEXPECTED,
}

internal fun serverSummary(settings: StreamSettings, canCheck: Boolean, result: TelemetryCheck?): ServerSummary = when {
    settings.telemetryAddress.let { it == null || it.host == StreamSettings().host } -> ServerSummary.NOT_SET
    !canCheck || settings.telemetryPassword.isEmpty() -> ServerSummary.UNCHECKED
    else -> when (result) {
        null -> ServerSummary.CHECKING
        TelemetryCheck.OK -> ServerSummary.CONNECTED
        TelemetryCheck.WRONG_PASSWORD -> ServerSummary.OLD_CODE
        TelemetryCheck.NO_ANSWER -> ServerSummary.NO_ANSWER
        TelemetryCheck.NO_LOCAL_ACCESS -> ServerSummary.NO_LOCAL_ACCESS
        TelemetryCheck.UNEXPECTED -> ServerSummary.UNEXPECTED
    }
}

/**
 * Подключён ли сервер. Проверяет сам: при открытии экрана и после каждой перемены адреса — новичок не должен знать, что
 * проверку надо просить.
 */
@Composable
internal fun ServerSummaryRow(settings: StreamSettings, telemetry: TelemetryControl?, onRetryVisible: (retry: (() -> Unit)?) -> Unit) {
    val address = settings.telemetryAddress
    val password = settings.telemetryPassword
    var attempt by remember { mutableStateOf(0) }
    var result by remember(address, settings.homeHost, password, attempt) { mutableStateOf<TelemetryCheck?>(null) }
    val summary = serverSummary(settings, telemetry != null, result)

    LaunchedEffect(address, settings.homeHost, password, attempt) {
        if (telemetry == null || summary != ServerSummary.CHECKING) return@LaunchedEffect
        // адрес ещё набирают — не стучимся на каждую цифру
        delay(TYPING_PAUSE_MS)
        result = telemetry.check(settings)
    }
    LaunchedEffect(summary) {
        onRetryVisible(if (summary.failed) ({ attempt++ }) else null)
    }

    val (title, text) = when (summary) {
        ServerSummary.NOT_SET -> stringResource(Res.string.server_not_set) to stringResource(Res.string.server_not_set_text)
        ServerSummary.UNCHECKED -> stringResource(Res.string.server_unchecked) to stringResource(Res.string.server_unchecked_text)
        ServerSummary.CHECKING -> stringResource(Res.string.server_checking) to null
        ServerSummary.CONNECTED -> stringResource(Res.string.server_connected) to stringResource(
            // домашнего адреса нет — выбирать не из чего, и обещать это нельзя
            if (settings.homeServer != null) Res.string.server_connected_text else Res.string.server_connected_ready,
        )
        ServerSummary.OLD_CODE -> stringResource(Res.string.server_old_code) to stringResource(Res.string.server_old_code_text)
        ServerSummary.NO_ANSWER ->
            stringResource(Res.string.server_no_answer) to stringResource(Res.string.server_no_answer_text, address?.port ?: TELEMETRY_PORT)
        ServerSummary.NO_LOCAL_ACCESS ->
            stringResource(Res.string.server_no_local_access) to stringResource(Res.string.settings_telemetry_no_local_access)
        ServerSummary.UNEXPECTED -> stringResource(Res.string.server_unexpected) to stringResource(Res.string.server_unexpected_text)
    }
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).background(DiscordColors.plate, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            val good = summary == ServerSummary.CONNECTED || summary == ServerSummary.UNCHECKED
            Icon(
                painter = painterResource(if (good) Res.drawable.check else if (summary == ServerSummary.CHECKING) Res.drawable.dots else Res.drawable.alert),
                contentDescription = null,
                tint = when {
                    summary == ServerSummary.CONNECTED -> DiscordColors.green
                    good || summary == ServerSummary.CHECKING -> DiscordColors.textSecondary
                    else -> DiscordColors.yellow
                },
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (text != null) Text(text, color = DiscordColors.textSecondary, style = streetBody)
        }
    }
}

private val ServerSummary.failed: Boolean
    get() = this == ServerSummary.NO_ANSWER || this == ServerSummary.NO_LOCAL_ACCESS || this == ServerSummary.UNEXPECTED

private const val TYPING_PAUSE_MS = 700L
