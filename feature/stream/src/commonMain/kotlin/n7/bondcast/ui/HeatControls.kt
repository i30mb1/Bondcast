package n7.bondcast.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import n7.bondcast.DiscordColors
import n7.bondcast.feature.stream.generated.resources.*
import n7.bondcast.thermal.HeatAlert
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.thermal.ThermalState
import n7.bondcast.thermal.alert
import n7.bondcast.ui.components.FlameIcon
import n7.bondcast.ui.components.RailButton
import n7.bondcast.ui.components.ThermalPanel
import n7.bondcast.ui.street.StreetOutlineButton
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource

/**
 * Кнопка нагрева. У новичка появляется, только когда телефон правда греется, и ещё полминуты после: иначе на самой границе она
 * мигала бы, сдвигая соседние кнопки под пальцем. Остаётся и пока экран затемнён — вернуть яркость больше неоткуда.
 */
@Composable
internal fun HeatRailButton(states: Flow<ThermalState>, mitigations: ThermalMitigations, expert: Boolean, panels: PanelManager) {
    // датчик отвечает раз в несколько секунд, а кнопке важна только граница; в свёрнутом приложении не спрашиваем вовсе
    val alert by remember(states) { states.map { it.alert }.distinctUntilChanged() }.collectAsStateWithLifecycle(HeatAlert.NONE)
    val brightness by mitigations.screenBrightness.collectAsState()
    var recent by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(alert) {
        if (alert != HeatAlert.NONE) {
            recent = true
        } else if (recent) {
            delay(COOLED_MS)
            recent = false
        }
    }
    val active = panels.isOpen(Panel.HEAT)
    if (!expert && alert == HeatAlert.NONE && !recent && !active && brightness == null) return
    RailButton(
        label = stringResource(Res.string.rail_heat),
        active = active,
        onClick = { panels.toggle(Panel.HEAT) },
        attention = when (alert) {
            HeatAlert.NONE -> null
            HeatAlert.WARN -> DiscordColors.yellow
            HeatAlert.BAD -> DiscordColors.danger
        },
        state = if (alert == HeatAlert.NONE) null else stringResource(Res.string.rail_heat_hot),
    ) { color ->
        FlameIcon(
            color = color,
            fill = when (alert) {
                HeatAlert.NONE -> 0f
                HeatAlert.WARN -> 0.5f
                HeatAlert.BAD -> 1f
            },
        )
    }
}

@Composable
internal fun HeatPanelHost(states: Flow<ThermalState>, mitigations: ThermalMitigations, expert: Boolean, panels: PanelManager) {
    val state by states.collectAsStateWithLifecycle(ThermalState.UNKNOWN)
    val brightness by mitigations.screenBrightness.collectAsState()
    val preview by mitigations.previewEnabled.collectAsState()
    ThermalPanel(
        state = state,
        brightness = brightness,
        onBrightness = mitigations::setScreenBrightness,
        previewEnabled = preview,
        onPreviewEnabled = mitigations::setPreviewEnabled,
        onClose = panels::close,
        expert = expert,
        onOpenLimits = { panels.open(Panel.LINK) },
    )
}

/** Вместо картинки, которую выключили ради прохлады. Кнопка нагрева к этому времени могла уйти, поэтому возврат — прямо тут. */
@Composable
internal fun PreviewOff(onAir: Boolean, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(Res.string.preview_off_title),
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        if (onAir) Text(stringResource(Res.string.preview_off_text), color = DiscordColors.textSecondary, style = streetBody, textAlign = TextAlign.Center)
        StreetOutlineButton(stringResource(Res.string.preview_off_restore), Modifier.padding(top = 8.dp), onClick = onRestore)
    }
}

private const val COOLED_MS = 30_000L
