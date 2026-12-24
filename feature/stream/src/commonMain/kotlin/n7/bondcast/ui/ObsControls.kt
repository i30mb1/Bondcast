package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.obs.ObsController
import n7.bondcast.obs.ObsPhase
import n7.bondcast.ui.components.ObsIcon
import n7.bondcast.ui.components.ObsPanel
import n7.bondcast.ui.components.RailButton
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ObsRailButton(obs: ObsController, panels: PanelManager) {
    val phase by obs.phase.collectAsState()
    RailButton(
        label = stringResource(Res.string.rail_obs),
        active = panels.isOpen(Panel.OBS),
        onClick = { panels.toggle(Panel.OBS) },
        attention = when (phase) {
            ObsPhase.AuthFailed -> DiscordColors.danger
            is ObsPhase.Retrying, is ObsPhase.NotReady -> DiscordColors.yellow
            else -> null
        },
    ) { ObsIcon(color = it) }
}

/** Соединение с OBS живёт, только пока открыто это окно. */
@Composable
internal fun ObsPanelHost(obs: ObsController, expert: Boolean, onClose: () -> Unit) {
    DisposableEffect(obs) {
        obs.setPanelVisible(true)
        onDispose { obs.setPanelVisible(false) }
    }
    val phase by obs.phase.collectAsState()
    val scenes by obs.scenes.collectAsState()
    val currentScene by obs.currentScene.collectAsState()
    val streamStatus by obs.streamStatus.collectAsState()
    val recordStatus by obs.recordStatus.collectAsState()
    val stats by obs.stats.collectAsState()
    val notice by obs.notice.collectAsState()
    ObsPanel(
        phase = phase,
        scenes = scenes,
        currentScene = currentScene,
        streamStatus = streamStatus,
        recordStatus = recordStatus,
        stats = stats,
        onSelectScene = obs::selectScene,
        onToggleStream = obs::toggleStream,
        onToggleRecord = obs::toggleRecord,
        onClose = onClose,
        expert = expert,
        notice = notice,
    )
}
