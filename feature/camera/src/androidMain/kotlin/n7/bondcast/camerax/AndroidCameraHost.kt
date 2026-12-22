package n7.bondcast.camerax

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.NightModeIndicator
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import n7.bondcast.stream.USB_CAMERA_ID
import n7.bondcast.uvc.UvcPreviewBus

/**
 * [CameraHost] на Android: CameraX (через [CameraControlBus] и [CameraXPreviewBus]) и USB-камера
 * (через [UvcPreviewBus]). Одиночка, как и шины, — камера в приложении одна.
 */
public object AndroidCameraHost : CameraHost {

    // LiveData камеры подписывается только с главного потока
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var generation = 0

    override val capabilities: StateFlow<CameraCapabilities> = CameraControlBus.camera
        .map { camera -> camera?.capabilities(++generation) ?: CameraCapabilities(generation = ++generation) }
        .stateIn(scope, SharingStarted.Eagerly, CameraCapabilities())

    override val nightModeRecommended: StateFlow<Boolean> = CameraControlBus.camera
        .flatMapLatest { camera -> camera?.nightModeIndicator() ?: flowOf(NightModeIndicator.UNKNOWN) }
        .map { it == NightModeIndicator.RECOMMENDED }
        .stateIn(scope, SharingStarted.Eagerly, false)

    override val pipSupported: StateFlow<Boolean> get() = CameraControlBus.pipSupported
    override val pipWanted: StateFlow<Boolean> get() = CameraControlBus.pipWanted
    override val pipLayout: StateFlow<PipLayout> get() = CameraControlBus.pipLayout
    override val stabilizationSupported: StateFlow<Boolean> get() = CameraControlBus.stabilizationSupported
    override val stabilizationWanted: StateFlow<Boolean> get() = CameraControlBus.stabilizationWanted
    override val stabilizationActive: StateFlow<Boolean> get() = CameraControlBus.stabilizationActive
    override val noiseReductionSupported: StateFlow<Boolean> get() = CameraControlBus.noiseReductionSupported
    override val noiseReductionWanted: StateFlow<Boolean> get() = CameraControlBus.noiseReductionWanted

    override fun setPipWanted(value: Boolean): Unit = CameraControlBus.setPipWanted(value)
    override fun setPipLayout(layout: PipLayout): Unit = CameraControlBus.setPipLayout(layout)
    override fun setPipMainIsBack(value: Boolean): Unit = CameraControlBus.setPipMainIsBack(value)
    override fun setStabilizationWanted(value: Boolean): Unit = CameraControlBus.setStabilizationWanted(value)
    override fun setNoiseReductionWanted(value: Boolean): Unit = CameraControlBus.setNoiseReductionWanted(value)

    override fun setAeAwbLock(locked: Boolean) {
        CameraControlBus.camera.value?.let { setAeAwbLock(it, locked) }
    }

    override fun setLowLightBoost(enabled: Boolean) {
        CameraControlBus.camera.value?.let { setLowLightBoost(it, enabled) }
    }

    override fun setExposureIndex(index: Int) {
        val camera = CameraControlBus.camera.value ?: return
        val range = camera.cameraInfo.exposureState.exposureCompensationRange
        camera.cameraControl.setExposureCompensationIndex(index.coerceIn(range.lower, range.upper))
    }

    @Composable
    override fun Preview(cameraId: String?, aspectRatio: Float, gesturesEnabled: Boolean, modifier: Modifier) {
        if (cameraId == USB_CAMERA_ID) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) = UvcPreviewBus.set(holder.surface)

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = UvcPreviewBus.set(holder.surface)

                            override fun surfaceDestroyed(holder: SurfaceHolder) = UvcPreviewBus.set(null)
                        })
                    }
                },
                modifier = modifier,
            )
            return
        }

        val picture by CameraXPreviewBus.picture.collectAsState()
        // Складной раскрыли/сложили, окно поменяло размер, экран включили: поверхность превью просим
        // заново, иначе CameraX продолжает отдавать кадр в старую и на экране чёрное. А пока картинки не видно — не рисуем её.
        val configuration = LocalConfiguration.current
        LifecycleStartEffect(configuration.screenWidthDp, configuration.screenHeightDp) {
            CameraXPreviewBus.onScreenShown()
            onStopOrDispose { CameraXPreviewBus.onScreenHidden() }
        }
        picture?.let { (request, upsideDown) ->
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                Box(modifier = Modifier.aspectRatio(aspectRatio)) {
                    // встроенные жесты вьюфайндера (camera-compose 1.7) — учитывают sensor-to-buffer
                    // трансформ (crop/поворот/зеркало), в отличие от прежней ручной обвязки
                    if (upsideDown) {
                        // SurfaceView вращать нельзя, поэтому TextureView; он дороже, и живёт только пока телефон перевёрнут.
                        // Касания поворачиваются вместе с картинкой: фокус и зум попадают куда надо.
                        CameraXViewfinder(
                            surfaceRequest = request,
                            modifier = Modifier.fillMaxSize().rotate(180f),
                            implementationMode = ImplementationMode.EMBEDDED,
                            isTapToFocusEnabled = gesturesEnabled,
                            isPinchToZoomEnabled = gesturesEnabled,
                        )
                    } else {
                        CameraXViewfinder(
                            surfaceRequest = request,
                            modifier = Modifier.fillMaxSize(),
                            isTapToFocusEnabled = gesturesEnabled,
                            isPinchToZoomEnabled = gesturesEnabled,
                        )
                    }
                }
            }
        }
    }

    private fun Camera.capabilities(generation: Int): CameraCapabilities {
        val exposure = cameraInfo.exposureState
        return CameraCapabilities(
            generation = generation,
            ready = true,
            lowLightBoost = cameraInfo.isLowLightBoostSupported(),
            exposureRange = if (exposure.isExposureCompensationSupported()) {
                exposure.exposureCompensationRange.let { it.lower..it.upper }
            } else {
                0..0
            },
            exposureStepEv = exposure.exposureCompensationStep.toFloat(),
        )
    }

    // «сцена тёмная — включить ночной режим?» — LiveData без доп. зависимости на lifecycle-livedata-ktx
    private fun Camera.nightModeIndicator() = callbackFlow {
        val liveData = cameraInfo.nightModeIndicator
        val observer = Observer<Int> { trySend(it) }
        liveData.observeForever(observer)
        awaitClose { liveData.removeObserver(observer) }
    }
}
