package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import n7.bondcast.camerax.CameraHost
import n7.bondcast.stream.USB_CAMERA_ID
import n7.bondcast.stream.StreamController
import n7.bondcast.ui.components.CameraExposure
import n7.bondcast.ui.components.CameraPanel
import n7.bondcast.ui.components.CameraSwitch
import n7.bondcast.ui.components.RailButton
import n7.bondcast.ui.components.CameraIcon
import n7.bondcast.thermal.ThermalMitigations
import n7.bondcast.feature.stream.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Ручки камеры, которых она сама не помнит: после переключения и пересборки их надо выставить заново. */
@Stable
internal class CameraTuning(locked: Boolean = false, night: Boolean = false, exposure: Int = 0) {
    var locked by mutableStateOf(locked)
    var night by mutableStateOf(night)
    var exposure by mutableStateOf(exposure)
}

@Composable
internal fun rememberCameraTuning(): CameraTuning = rememberSaveable(
    saver = listSaver(
        save = { listOf(it.locked, it.night, it.exposure) },
        restore = { CameraTuning(it[0] as Boolean, it[1] as Boolean, it[2] as Int) },
    ),
) { CameraTuning() }

/** Отдельно от окна: камера пересобирается и когда оно закрыто. */
@Composable
internal fun CameraTuningEffects(host: CameraHost, tuning: CameraTuning) {
    val capabilities by host.capabilities.collectAsState()
    if (!capabilities.ready) return
    SideEffect(capabilities.generation, tuning.locked) { host.setAeAwbLock(tuning.locked) }
    SideEffect(capabilities.generation, tuning.night) { host.setLowLightBoost(tuning.night) }
    SideEffect(capabilities.generation, tuning.exposure) {
        host.setExposureIndex(tuning.exposure.coerceIn(capabilities.exposureRange))
    }
}

@Composable
internal fun CameraRailButton(controller: StreamController, host: CameraHost, tuning: CameraTuning, panels: PanelManager) {
    val cameras by controller.cameras.collectAsState()
    if (cameras.isEmpty()) return
    val dark by host.nightModeRecommended.collectAsState()
    val suggest = dark && !tuning.night
    RailButton(
        label = stringResource(Res.string.rail_camera),
        active = panels.isOpen(Panel.CAMERA),
        onClick = { panels.toggle(Panel.CAMERA) },
        state = if (suggest) stringResource(Res.string.rail_camera_dark) else null,
    ) { CameraIcon(color = it, showBadge = suggest) }
}

@Composable
internal fun CameraPanelHost(
    controller: StreamController,
    host: CameraHost,
    tuning: CameraTuning,
    mitigations: ThermalMitigations,
    expert: Boolean,
    onClose: () -> Unit,
) {
    val cameras by controller.cameras.collectAsState()
    val current by controller.currentCamera.collectAsState()
    val capabilities by host.capabilities.collectAsState()
    val pipSupported by host.pipSupported.collectAsState()
    val pip by host.pipWanted.collectAsState()
    val pipLayout by host.pipLayout.collectAsState()
    val pipNotice by host.pipNotice.collectAsState()
    // открыты обе, а кнопка выбирает лишь сторону: какая из них на весь кадр
    val pipBySide = pip && !host.pipMainIsAnyCamera
    val stabilizationSupported by host.stabilizationSupported.collectAsState()
    val stabilization by host.stabilizationWanted.collectAsState()
    val stabilizationActive by host.stabilizationActive.collectAsState()
    val noiseSupported by host.noiseReductionSupported.collectAsState()
    val noise by host.noiseReductionWanted.collectAsState()
    val preview by mitigations.previewEnabled.collectAsState()
    val dark by host.nightModeRecommended.collectAsState()
    // у камеры по USB своих ручек нет
    val tunable = current?.id != USB_CAMERA_ID && capabilities.ready

    CameraPanel(
        cameras = cameras,
        isSelected = { if (pipBySide && it.id != USB_CAMERA_ID) it.isFront != pipLayout.mainIsBack else it.id == current?.id },
        onSelect = { if (pipBySide && it.id != USB_CAMERA_ID) host.setPipMainIsBack(!it.isFront) else controller.selectCamera(it) },
        onClose = onClose,
        expert = expert,
        preview = CameraSwitch(preview, mitigations::setPreviewEnabled),
        secondCamera = CameraSwitch(pip, host::setPipWanted).takeIf { pipSupported },
        secondCameraToAny = host.pipMainIsAnyCamera,
        secondCameraNotice = pipNotice,
        stabilization = CameraSwitch(stabilization, host::setStabilizationWanted).takeIf { tunable && stabilizationSupported },
        stabilizationMissing = stabilization && !stabilizationActive,
        noiseReduction = CameraSwitch(noise, host::setNoiseReductionWanted).takeIf { tunable && noiseSupported },
        aeAwbLock = CameraSwitch(tuning.locked) { tuning.locked = it }.takeIf { tunable },
        exposure = CameraExposure(tuning.exposure, capabilities.exposureRange, capabilities.exposureStepEv) { tuning.exposure = it }
            .takeIf { tunable && capabilities.exposureSupported },
        nightMode = CameraSwitch(tuning.night) { tuning.night = it }.takeIf { capabilities.ready && capabilities.lowLightBoost },
        nightModeSuggested = dark && !tuning.night,
    )
}
