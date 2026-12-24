package n7.bondcast.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import n7.bondcast.DiscordColors
import n7.bondcast.camerax.PipNotice
import n7.bondcast.feature.camera.generated.resources.*
import n7.bondcast.stream.CameraOption
import n7.bondcast.ui.street.StreetChip
import n7.bondcast.ui.street.StreetPanelScaffold
import n7.bondcast.ui.street.StreetStepperRow
import n7.bondcast.ui.street.StreetSwitchRow
import n7.bondcast.ui.street.streetBody
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/** Переключатель камеры; null вместо него — телефон этого не умеет, и строки нет вовсе. */
public class CameraSwitch(public val on: Boolean, public val set: (Boolean) -> Unit)

/** Яркость кадра: [index] — в шагах камеры, [stepEv] — сколько EV в одном шаге. */
public class CameraExposure(
    public val index: Int,
    public val range: IntRange,
    public val stepEv: Float,
    public val set: (Int) -> Unit,
)

/**
 * У новичка — только то, что меняет картинку на глаз. Остальное показываем эксперту, а ещё тому, у кого оно осталось включено
 * с тех пор, как он сам был экспертом: иначе замершую яркость было бы нечем вернуть.
 */
@Composable
public fun CameraPanel(
    cameras: List<CameraOption>,
    isSelected: (CameraOption) -> Boolean,
    onSelect: (CameraOption) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    expert: Boolean = false,
    preview: CameraSwitch? = null,
    secondCamera: CameraSwitch? = null,
    /** С двумя камерами на весь кадр можно выбрать любую, а не только сторону. */
    secondCameraToAny: Boolean = false,
    secondCameraNotice: PipNotice? = null,
    stabilization: CameraSwitch? = null,
    /** Стабилизация включена, но в этот режим съёмки не влезла. */
    stabilizationMissing: Boolean = false,
    noiseReduction: CameraSwitch? = null,
    aeAwbLock: CameraSwitch? = null,
    exposure: CameraExposure? = null,
    nightMode: CameraSwitch? = null,
    nightModeSuggested: Boolean = false,
) {
    fun info(text: String): String? = text.takeIf { expert }

    StreetPanelScaffold(title = stringResource(Res.string.camera_panel_title), onClose = onClose, modifier = modifier) {
        if (cameras.size > 1) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cameras.chunked(IN_ROW).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { camera ->
                            StreetChip(camera.label, isSelected(camera), Modifier.weight(1f), role = Role.RadioButton) { onSelect(camera) }
                        }
                    }
                }
            }
        }
        if (preview != null && expert) {
            StreetSwitchRow(
                stringResource(Res.string.camera_panel_preview_label),
                preview.on,
                preview.set,
                info = stringResource(Res.string.camera_panel_preview_info),
            )
        }
        if (secondCamera != null) {
            StreetSwitchRow(
                stringResource(Res.string.camera_panel_pip_label),
                secondCamera.on,
                secondCamera.set,
                info = info(stringResource(if (secondCameraToAny) Res.string.camera_panel_pip_any_info else Res.string.camera_panel_pip_info)),
            )
            if (secondCameraNotice != null) {
                PanelHint(stringResource(secondCameraNotice.text), DiscordColors.yellow)
            } else if (secondCamera.on) {
                PanelHint(stringResource(if (secondCameraToAny) Res.string.camera_panel_pip_any_hint else Res.string.camera_panel_pip_hint))
            }
        }
        if (stabilization != null) {
            StreetSwitchRow(
                stringResource(Res.string.camera_panel_stabilization_label),
                stabilization.on,
                stabilization.set,
                info = info(stringResource(Res.string.camera_panel_stabilization_info)),
            )
            if (stabilizationMissing) PanelHint(stringResource(Res.string.camera_panel_stabilization_unsupported_hint))
        }
        if (nightMode != null) {
            StreetSwitchRow(stringResource(Res.string.camera_panel_night_mode_label), nightMode.on, nightMode.set)
            if (nightModeSuggested) {
                PanelHint(stringResource(Res.string.camera_panel_night_mode_suggestion_hint), DiscordColors.yellow)
            }
        }
        if (exposure != null) {
            // шаг камеры — шестая часть EV, на глаз его не видно: новичку кнопка сдвигает сразу на половину
            val jump = if (expert) 1 else (NOVICE_STEP_EV / exposure.stepEv).roundToInt().coerceAtLeast(1)
            StreetStepperRow(
                label = stringResource(Res.string.camera_panel_exposure_label),
                value = formatEv(exposure.index * exposure.stepEv, unit = expert),
                onLess = { exposure.set((exposure.index - jump).coerceIn(exposure.range)) },
                onMore = { exposure.set((exposure.index + jump).coerceIn(exposure.range)) },
                lessEnabled = exposure.index > exposure.range.first,
                moreEnabled = exposure.index < exposure.range.last,
            )
        }
        if (noiseReduction != null && (expert || !noiseReduction.on)) {
            StreetSwitchRow(
                stringResource(Res.string.camera_panel_noise_reduction_label),
                noiseReduction.on,
                noiseReduction.set,
                info = info(stringResource(Res.string.camera_panel_noise_reduction_info)),
            )
        }
        if (aeAwbLock != null && (expert || aeAwbLock.on)) {
            StreetSwitchRow(
                stringResource(Res.string.camera_panel_ae_awb_lock_label),
                aeAwbLock.on,
                aeAwbLock.set,
                info = info(stringResource(Res.string.camera_panel_ae_awb_lock_info)),
            )
        }
    }
}

private val PipNotice.text: StringResource
    get() = when (this) {
        PipNotice.TOO_HOT -> Res.string.camera_panel_pip_too_hot
        PipNotice.FAILED -> Res.string.camera_panel_pip_failed
    }

@Composable
private fun PanelHint(text: String, color: Color = DiscordColors.textSecondary) {
    Text(text = text, color = color, style = streetBody)
}

@Composable
private fun formatEv(value: Float, unit: Boolean): String {
    // всегда с точкой, как в интерфейсах камер: «+0.7 EV»
    val tenths = abs(value * 10f).roundToInt()
    val sign = if (tenths == 0) "" else if (value > 0) "+" else "−"
    val number = if (tenths == 0) "0" else "$sign${tenths / 10}.${tenths % 10}"
    return if (unit) stringResource(Res.string.camera_panel_exposure_value_ev, number) else number
}

private const val IN_ROW = 3
private const val NOVICE_STEP_EV = 0.5f
