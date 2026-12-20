package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.obs.generated.resources.*
import n7.bondcast.obs.ObsPhase
import n7.bondcast.obs.ObsRecordStatus
import n7.bondcast.obs.ObsStats
import n7.bondcast.obs.ObsStreamStatus
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.streetBody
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
            StreetChip(
                text = stringResource(if (streaming) Res.string.obs_stream_stop_button else Res.string.obs_stream_start_button),
                selected = false,
                modifier = Modifier.weight(1f),
                enabled = connected,
                onClick = onToggleStream,
            )
            StreetChip(
                text = stringResource(if (recording) Res.string.obs_record_stop_button else Res.string.obs_record_start_button),
                selected = false,
                modifier = Modifier.weight(1f),
                enabled = connected,
                onClick = onToggleRecord,
            )
        }
        if (connected && expert) Readings(stats, streamStatus, recordStatus)
    }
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
