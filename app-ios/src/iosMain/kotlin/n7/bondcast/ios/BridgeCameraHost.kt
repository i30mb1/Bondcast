package n7.bondcast.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import n7.bondcast.camerax.CameraCapabilities
import n7.bondcast.camerax.CameraHeat
import n7.bondcast.camerax.CameraHost
import n7.bondcast.camerax.PipLayout
import n7.bondcast.camerax.PipNotice
import n7.bondcast.camerax.SecondCamera
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * [CameraHost] на iOS поверх [MediaBridge]. Шумодава нет: его переключатель на экране скрыт, потому что `supported` — false.
 * Вторая камера врезкой — в [SecondCamera], здесь она только показана экрану.
 */
internal class BridgeCameraHost(private val bridge: MediaBridge) : CameraHost {

    private var generation = 0
    private val _capabilities = MutableStateFlow(CameraCapabilities())
    override val capabilities: StateFlow<CameraCapabilities> = _capabilities.asStateFlow()

    // iOS сама поднимает усиление в темноте, отдельной подсказки «включи ночной режим» нет
    override val nightModeRecommended: StateFlow<Boolean> = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pair = BridgeCameraPair(bridge)
    private val second = SecondCamera(pair, scope, onReopened = ::onCameraChanged).also { pair.setOnLost(it::onLost) }

    override val pipSupported: StateFlow<Boolean> get() = second.supported
    override val pipWanted: StateFlow<Boolean> get() = second.wanted
    override val pipLayout: StateFlow<PipLayout> get() = second.layout
    override val pipMainIsAnyCamera: Boolean get() = true
    override val pipNotice: StateFlow<PipNotice?> get() = second.notice

    private val _stabilizationSupported = MutableStateFlow(false)
    override val stabilizationSupported: StateFlow<Boolean> = _stabilizationSupported.asStateFlow()
    private val _stabilizationWanted = MutableStateFlow(true)
    override val stabilizationWanted: StateFlow<Boolean> = _stabilizationWanted.asStateFlow()
    override val stabilizationActive: StateFlow<Boolean> get() = stabilizationWanted

    override val noiseReductionSupported: StateFlow<Boolean> = MutableStateFlow(false)
    override val noiseReductionWanted: StateFlow<Boolean> = MutableStateFlow(false)

    /** Открыть камеру на весь кадр; врезка к ней подберётся сама. @return текст ошибки, null — открылась */
    suspend fun open(id: String): String? = second.open(id)

    /** За эфиром и нагревом вторая камера следит всё время, а не пока открыт её экран. */
    fun follow(onAir: Flow<Boolean>, heat: Flow<CameraHeat>) {
        scope.launch {
            onAir.collect {
                second.setOnAir(it)
                pair.setOnAir(it)
            }
        }
        scope.launch { heat.collect(second::onHeat) }
    }

    /** Мост открыл другую камеру — перечитываем, что она умеет. */
    fun onCameraChanged() {
        val caps = bridge.capabilities()
        _stabilizationSupported.value = caps.stabilization
        if (caps.stabilization) bridge.setStabilization(_stabilizationWanted.value)
        _capabilities.value = CameraCapabilities(
            generation = ++generation,
            ready = caps.ready,
            lowLightBoost = caps.lowLightBoost,
            exposureRange = exposureSteps(caps.minExposureBias)..exposureSteps(caps.maxExposureBias),
            exposureStepEv = EXPOSURE_STEP_EV,
        )
    }

    override fun setPipWanted(value: Boolean): Unit = second.setWanted(value)
    override fun setPipLayout(layout: PipLayout): Unit = second.setLayout(layout)

    // основную выбирают кнопкой самой камеры, см. pipMainIsAnyCamera
    override fun setPipMainIsBack(value: Boolean): Unit = Unit

    override fun setStabilizationWanted(value: Boolean) {
        _stabilizationWanted.value = value
        bridge.setStabilization(value)
    }

    override fun setNoiseReductionWanted(value: Boolean): Unit = Unit

    override fun setAeAwbLock(locked: Boolean): Unit = bridge.setAeAwbLock(locked)

    override fun setLowLightBoost(enabled: Boolean): Unit = bridge.setLowLightBoost(enabled)

    override fun setExposureIndex(index: Int) {
        val range = _capabilities.value.exposureRange
        bridge.setExposureBias(index.coerceIn(range) * EXPOSURE_STEP_EV)
    }

    @Composable
    override fun Preview(cameraId: String?, aspectRatio: Float, gesturesEnabled: Boolean, modifier: Modifier) {
        // Замок экрана снимает KeepScreenOn на экране эфира — по фазе эфира, а не по превью:
        // превью выключают ради охлаждения, и тогда телефон блокировался прямо в эфире.
        //
        // Пока превью на экране — видеотракт шлёт в него кадры; ушло с экрана (выключили ради
        // охлаждения или открыли настройки) — перестаёт, и телефон не греет зря.
        DisposableEffect(Unit) {
            bridge.setPreviewEnabled(true)
            onDispose { bridge.setPreviewEnabled(false) }
        }
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.aspectRatio(aspectRatio)) {
                UIKitView(
                    factory = { bridge.previewView() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    private companion object {
        // треть EV — шаг, к которому привыкли по камерам; диапазон ограничен ±2 EV, как у Android-камер
        const val EXPOSURE_STEP_EV = 1f / 3f
        const val MAX_EXPOSURE_STEPS = 6

        fun exposureSteps(ev: Float): Int =
            (if (ev < 0) -floor(-ev / EXPOSURE_STEP_EV) else floor(ev / EXPOSURE_STEP_EV)).roundToInt()
                .coerceIn(-MAX_EXPOSURE_STEPS, MAX_EXPOSURE_STEPS)
    }
}
