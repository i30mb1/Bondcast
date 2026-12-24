package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import n7.bondcast.DiscordColors
import n7.bondcast.feature.obs.generated.resources.*
import n7.bondcast.obs.ObsNotice
import n7.bondcast.obs.ObsPhase
import n7.bondcast.obs.ObsRecordStatus
import n7.bondcast.obs.ObsStats
import n7.bondcast.obs.ObsStreamStatus
import n7.bondcast.obs.ObsTrouble
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Пульт OBS: сцены, эфир и запись. Загрузку компьютера и пропуск кадров видит только эксперт. */
@Composable
public fun ObsPanel(
    phase: ObsPhase,
    scenes: List<String>,
    currentScene: String?,
    streamStatus: ObsStreamStatus?,
    recordStatus: ObsRecordStatus?,
    stats: ObsStats?,
    onSelectScene: (String) -> Unit,
    onToggleStream: () -> Unit,
    onToggleRecord: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    expert: Boolean = false,
    notice: ObsNotice? = null,
) {
    val connected = phase is ObsPhase.Connected
    StreetPanelScaffold(
        title = stringResource(
            when (phase) {
                ObsPhase.Disconnected -> Res.string.obs_phase_disconnected
                ObsPhase.Connecting -> Res.string.obs_phase_connecting
                ObsPhase.Connected -> Res.string.obs_phase_connected
                ObsPhase.AuthFailed -> Res.string.obs_phase_auth_failed
                is ObsPhase.Retrying -> Res.string.obs_phase_retrying
                is ObsPhase.NotReady -> phase.trouble.title
            },
        ),
        onClose = onClose,
        modifier = modifier,
        info = if (expert) stringResource(Res.string.obs_panel_info) else null,
    ) {
        when (phase) {
            ObsPhase.AuthFailed -> InfoLine(stringResource(Res.string.obs_auth_failed_error))
            is ObsPhase.Retrying -> {
                InfoLine(stringResource(Res.string.obs_retrying_error))
                val cause = phase.cause
                if (expert && cause != null) InfoLine("#${phase.attempt}: $cause")
            }
            is ObsPhase.NotReady -> {
                InfoLine(stringResource(phase.trouble.advice))
                return@StreetPanelScaffold
            }
            else -> Unit
        }

        if (scenes.isNotEmpty()) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                scenes.forEach { scene ->
                    StreetChip(scene, scene == currentScene, Modifier.fillMaxWidth(), enabled = connected, role = Role.RadioButton) {
                        onSelectScene(scene)
                    }
                }
            }
            HorizontalDivider(color = DiscordColors.divider)
        }

        val streaming = streamStatus?.active == true
        val recording = recordStatus?.active == true
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreamChip(streaming, connected, Modifier.weight(1f), onToggleStream)
            StreetChip(
                text = stringResource(if (recording) Res.string.obs_record_stop_button else Res.string.obs_record_start_button),
                selected = false,
                modifier = Modifier.weight(1f),
                enabled = connected,
                onClick = onToggleRecord,
            )
        }
        notice?.let { InfoLine(stringResource(it.text)) }
        if (connected && expert) Readings(stats, streamStatus, recordStatus)
    }
}

/** Остановить эфир с первого касания нельзя: телефон в кармане или на ходу, а у зрителей всё кончится. */
@Composable
private fun StreamChip(streaming: Boolean, enabled: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    var sure by remember(streaming) { mutableStateOf(false) }
    LaunchedEffect(sure) {
        if (sure) {
            delay(SURE_MS)
            sure = false
        }
    }
    StreetChip(
        text = stringResource(
            when {
                !streaming -> Res.string.obs_stream_start_button
                sure -> Res.string.obs_stream_stop_sure
                else -> Res.string.obs_stream_stop_button
            },
        ),
        selected = sure,
        modifier = modifier,
        enabled = enabled,
    ) {
        if (streaming && !sure) {
            sure = true
        } else {
            sure = false
            onToggle()
        }
    }
}

private const val SURE_MS = 4_000L

private val ObsNotice.text: StringResource
    get() = when (this) {
        ObsNotice.WORKING -> Res.string.obs_notice_working
        ObsNotice.LOST -> Res.string.obs_notice_lost
        ObsNotice.NOT_DONE -> Res.string.obs_notice_not_done
    }

private val ObsTrouble.title: StringResource
    get() = when (this) {
        ObsTrouble.OBS_CLOSED -> Res.string.obs_trouble_closed_title
        ObsTrouble.NOT_LINKED -> Res.string.obs_trouble_not_linked_title
        ObsTrouble.OBS_SILENT -> Res.string.obs_phase_retrying
        ObsTrouble.SERVER_SILENT -> Res.string.obs_trouble_server_title
        ObsTrouble.OLD_SERVER -> Res.string.obs_trouble_old_server_title
        ObsTrouble.WRONG_PASSWORD -> Res.string.obs_trouble_password_title
    }

private val ObsTrouble.advice: StringResource
    get() = when (this) {
        ObsTrouble.OBS_CLOSED -> Res.string.obs_trouble_closed_text
        ObsTrouble.NOT_LINKED -> Res.string.obs_trouble_not_linked_text
        ObsTrouble.OBS_SILENT -> Res.string.obs_trouble_silent_text
        ObsTrouble.SERVER_SILENT -> Res.string.obs_trouble_server_text
        ObsTrouble.OLD_SERVER -> Res.string.obs_trouble_old_server_text
        ObsTrouble.WRONG_PASSWORD -> Res.string.obs_trouble_password_text
    }

@Composable
private fun Readings(stats: ObsStats?, streamStatus: ObsStreamStatus?, recordStatus: ObsRecordStatus?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stats?.let {
            InfoLine(stringResource(Res.string.obs_stats_cpu_fps_label, formatDecimal(it.cpuUsage, 1), it.activeFps.roundToInt()))
            InfoLine(
                stringResource(
                    Res.string.obs_stats_dropped_frames_label,
                    it.renderSkippedFrames,
                    it.renderTotalFrames,
                    it.outputSkippedFrames,
                    it.outputTotalFrames,
                ),
            )
        }
        streamStatus?.takeIf { it.active }?.let {
            val bitrateSuffix = it.kbps?.let { k -> stringResource(Res.string.obs_stats_stream_bitrate_suffix, k) } ?: ""
            InfoLine(stringResource(Res.string.obs_stats_stream_label, it.timecode.substringBefore('.'), bitrateSuffix))
        }
        recordStatus?.takeIf { it.active }?.let {
            InfoLine(stringResource(Res.string.obs_stats_record_label, it.timecode.substringBefore('.')))
        }
    }
}

@Composable
private fun InfoLine(text: String) {
    Text(text = text, color = DiscordColors.textSecondary, style = streetBody)
}
