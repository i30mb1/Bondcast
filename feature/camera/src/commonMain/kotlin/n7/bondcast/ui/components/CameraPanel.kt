package n7.bondcast.ui.components

import kotlin.math.roundToInt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.feature.camera.generated.resources.*
import n7.bondcast.stream.CameraOption
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.StreetSectionLabel
import n7.bondcast.ui.street.streetBody
import n7.bondcast.ui.street.streetLabel

@Composable
public fun CameraPanel(
    cameras: List<CameraOption>,
    current: CameraOption?,
    onSelect: (CameraOption) -> Unit,
    previewEnabled: Boolean,
    onPreviewEnabled: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    // управление камерой (стаб/AE-AWB/LLB) доступно только для CameraX-источника, не для USB
    cameraControlsAvailable: Boolean = false,
    pipSupported: Boolean = false,
    pipEnabled: Boolean = false,
    onPipEnabled: (Boolean) -> Unit = {},
    // в PiP основная камера — фронтальная (вторая уходит во врезку)
    pipMainIsFront: Boolean = false,
    stabilizationSupported: Boolean = false,
    stabilizationEnabled: Boolean = false,
    stabilizationActive: Boolean = false,
    onStabilizationEnabled: (Boolean) -> Unit = {},
    noiseReductionSupported: Boolean = false,
    noiseReductionEnabled: Boolean = false,
    onNoiseReductionEnabled: (Boolean) -> Unit = {},
    aeAwbLocked: Boolean = false,
    onAeAwbLocked: (Boolean) -> Unit = {},
    exposureSupported: Boolean = false,
    exposureIndex: Int = 0,
    exposureRange: IntRange = 0..0,
    exposureStepEv: Float = 0f,
    onExposureIndexChange: (Int) -> Unit = {},
    llbAvailable: Boolean = false,
    llbEnabled: Boolean = false,
    onLlbEnabled: (Boolean) -> Unit = {},
    nightModeSuggested: Boolean = false,
) {
    val onLabel = stringResource(Res.string.camera_panel_on_button)
    val offLabel = stringResource(Res.string.camera_panel_off_button)

    StreetPanelScaffold(title = stringResource(Res.string.camera_panel_title), onClose = onClose, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            cameras.forEach { cam ->
                // в PiP открыты обе камеры, поэтому подсвечена не «выбранная», а основная —
                // та, что на весь кадр; вторая в это время во врезке
                val selected = if (pipEnabled) cam.isFront == pipMainIsFront else cam == current
                StreetChip(cam.label, selected, Modifier.fillMaxWidth()) { onSelect(cam) }
            }
        }

        PanelLabel(stringResource(Res.string.camera_panel_preview_label), info = stringResource(Res.string.camera_panel_preview_info))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreetChip(onLabel, previewEnabled, Modifier.weight(1f)) { onPreviewEnabled(true) }
            StreetChip(offLabel, !previewEnabled, Modifier.weight(1f)) { onPreviewEnabled(false) }
        }

        if (cameraControlsAvailable && pipSupported) {
            PanelLabel(
                stringResource(Res.string.camera_panel_pip_label),
                info = stringResource(Res.string.camera_panel_pip_info),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StreetChip(onLabel, pipEnabled, Modifier.weight(1f)) { onPipEnabled(true) }
                StreetChip(offLabel, !pipEnabled, Modifier.weight(1f)) { onPipEnabled(false) }
            }
            if (pipEnabled) PanelHint(stringResource(Res.string.camera_panel_pip_hint))
        }

        if (cameraControlsAvailable && stabilizationSupported) {
            PanelLabel(
                stringResource(Res.string.camera_panel_stabilization_label),
                info = stringResource(Res.string.camera_panel_stabilization_info),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StreetChip(onLabel, stabilizationEnabled, Modifier.weight(1f)) { onStabilizationEnabled(true) }
                StreetChip(offLabel, !stabilizationEnabled, Modifier.weight(1f)) { onStabilizationEnabled(false) }
            }
            if (stabilizationEnabled && !stabilizationActive) {
                PanelHint(stringResource(Res.string.camera_panel_stabilization_unsupported_hint))
            }
        }

        if (cameraControlsAvailable && noiseReductionSupported) {
            PanelLabel(
                stringResource(Res.string.camera_panel_noise_reduction_label),
                info = stringResource(Res.string.camera_panel_noise_reduction_info),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StreetChip(onLabel, noiseReductionEnabled, Modifier.weight(1f)) { onNoiseReductionEnabled(true) }
                StreetChip(offLabel, !noiseReductionEnabled, Modifier.weight(1f)) { onNoiseReductionEnabled(false) }
            }
        }

        if (cameraControlsAvailable) {
            PanelLabel(
                stringResource(Res.string.camera_panel_ae_awb_lock_label),
                info = stringResource(Res.string.camera_panel_ae_awb_lock_info),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StreetChip(onLabel, aeAwbLocked, Modifier.weight(1f)) { onAeAwbLocked(true) }
                StreetChip(offLabel, !aeAwbLocked, Modifier.weight(1f)) { onAeAwbLocked(false) }
            }

            if (exposureSupported) {
                PanelLabel(stringResource(Res.string.camera_panel_exposure_label))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StreetChip(
                        stringResource(Res.string.camera_panel_exposure_decrease_button),
                        false,
                        Modifier.weight(1f),
                        enabled = exposureIndex > exposureRange.first,
                    ) {
                        onExposureIndexChange((exposureIndex - 1).coerceIn(exposureRange))
                    }
                    Text(
                        text = formatEv(exposureIndex * exposureStepEv),
                        color = DiscordColors.textSecondary,
                        style = streetLabel,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    StreetChip(
                        stringResource(Res.string.camera_panel_exposure_increase_button),
                        false,
                        Modifier.weight(1f),
                        enabled = exposureIndex < exposureRange.last,
                    ) {
                        onExposureIndexChange((exposureIndex + 1).coerceIn(exposureRange))
                    }
                }
            }

            if (llbAvailable) {
                PanelLabel(stringResource(Res.string.camera_panel_night_mode_label))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StreetChip(onLabel, llbEnabled, Modifier.weight(1f)) { onLlbEnabled(true) }
                    StreetChip(offLabel, !llbEnabled, Modifier.weight(1f)) { onLlbEnabled(false) }
                }
                if (nightModeSuggested) {
                    Text(
                        text = stringResource(Res.string.camera_panel_night_mode_suggestion_hint),
                        color = DiscordColors.yellow,
                        style = streetBody,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PanelLabel(text: String, info: String? = null) {
    StreetSectionLabel(text = text, info = info)
}

@Composable
internal fun PanelHint(text: String) {
    Text(
        text = text,
        color = DiscordColors.textMuted,
        style = streetBody,
    )
}

@Composable
private fun formatEv(value: Float): String {
    if (value == 0f) return stringResource(Res.string.camera_panel_exposure_zero_ev)
    // всегда с точкой, как в интерфейсах камер: «+0.7 EV»
    val tenths = kotlin.math.abs(value * 10f).roundToInt()
    val sign = if (value > 0) "+" else if (tenths > 0 && value < 0) "-" else ""
    val formatted = "$sign${tenths / 10}.${tenths % 10}"
    return stringResource(Res.string.camera_panel_exposure_value_ev, formatted)
}
