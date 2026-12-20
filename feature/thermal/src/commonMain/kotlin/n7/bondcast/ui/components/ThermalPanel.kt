package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.thermal.generated.resources.*
import n7.bondcast.temperatureColor
import n7.bondcast.thermal.HeatAlert
import n7.bondcast.thermal.ThermalState
import n7.bondcast.thermal.ThermalStatus
import n7.bondcast.thermal.alert
import n7.bondcast.ui.formatDecimal
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.StreetRowLabel
import n7.bondcast.ui.street.StreetStatCard
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Что сделать, чтобы телефон остыл. Градусы и проценты видит только эксперт. */
@Composable
public fun ThermalPanel(
    state: ThermalState,
    brightness: Float?,
    onBrightness: (Float?) -> Unit,
    previewEnabled: Boolean,
    onPreviewEnabled: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    expert: Boolean = false,
    onOpenLimits: () -> Unit = {},
) {
    val hot = state.alert != HeatAlert.NONE
    StreetPanelScaffold(
        title = stringResource(
            when {
                hot -> Res.string.thermal_hot_title
                expert -> Res.string.thermal_panel_title
                else -> Res.string.thermal_cooled_title
            },
        ),
        onClose = onClose,
        modifier = modifier,
        info = if (expert) stringResource(Res.string.thermal_info_main) else null,
    ) {
        HotOrNot(hot)
        StreetRowLabel(stringResource(Res.string.thermal_brightness_label))
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (level in BRIGHTNESS) {
                StreetChip(
                    text = level?.let { "${(it * 100).roundToInt()}%" } ?: stringResource(Res.string.thermal_brightness_auto),
                    selected = brightness == level,
                    modifier = Modifier.weight(1f),
                    role = Role.RadioButton,
                ) { onBrightness(level) }
            }
        }
        StreetSwitchRow(stringResource(Res.string.thermal_preview_label), previewEnabled, onPreviewEnabled)
        Note(stringResource(Res.string.thermal_preview_text))
        if (expert) Readings(state, hot, onOpenLimits)
    }
}

/**
 * Место всегда под оба текста: телефон остывает сам по себе, и строка, исчезнув, увела бы кнопки яркости из-под пальца.
 */
@Composable
private fun HotOrNot(hot: Boolean) {
    Box {
        for ((text, shown) in listOf(Res.string.thermal_hot_text to hot, Res.string.thermal_cooled_text to !hot)) {
            Box(if (shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}) { Note(stringResource(text)) }
        }
    }
}

@Composable
private fun Readings(state: ThermalState, hot: Boolean, onOpenLimits: () -> Unit) {
    if (hot) StreetChip(stringResource(Res.string.thermal_advice_bitrate), false, Modifier.fillMaxWidth(), onClick = onOpenLimits)
    StreetStatCard(
        label = stringResource(Res.string.thermal_status_label),
        value = thermalStatusText(state.status),
        modifier = Modifier.fillMaxWidth(),
        labelColor = temperatureColor(state.heat),
        info = stringResource(Res.string.thermal_info_status),
        // фраза на всю ширину карточки в 22sp давит сильнее, чем короткие числа соседних
        valueFontSize = 16.sp,
    )
    val headroom = state.headroom
    val battery = state.batteryTempC
    if (headroom == null && battery == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (headroom != null) {
            StreetStatCard(
                label = stringResource(Res.string.thermal_load_label),
                value = (headroom * 100).roundToInt().toString(),
                modifier = Modifier.weight(1f),
                unit = "%",
                labelColor = temperatureColor(headroom.coerceIn(0f, 1f)),
                info = stringResource(Res.string.thermal_info_load),
            )
        }
        if (battery != null) {
            StreetStatCard(
                label = stringResource(Res.string.thermal_battery_label),
                value = formatDecimal(battery, 1),
                modifier = Modifier.weight(1f),
                unit = stringResource(Res.string.thermal_unit_celsius),
                labelColor = DiscordColors.textSecondary,
                info = stringResource(Res.string.thermal_info_battery),
            )
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = DiscordColors.textSecondary, style = streetBody)
}

@Composable
private fun thermalStatusText(status: Int): String = when (status) {
    ThermalStatus.NONE -> stringResource(Res.string.thermal_status_none)
    ThermalStatus.LIGHT -> stringResource(Res.string.thermal_status_light)
    ThermalStatus.MODERATE -> stringResource(Res.string.thermal_status_moderate)
    ThermalStatus.SEVERE -> stringResource(Res.string.thermal_status_severe)
    ThermalStatus.CRITICAL -> stringResource(Res.string.thermal_status_critical)
    ThermalStatus.EMERGENCY -> stringResource(Res.string.thermal_status_emergency)
    ThermalStatus.SHUTDOWN -> stringResource(Res.string.thermal_status_shutdown)
    else -> stringResource(Res.string.thermal_status_unknown)
}

/** null — яркость выбирает телефон. */
private val BRIGHTNESS = listOf(null, 0.5f, 0.25f, 0.1f)
