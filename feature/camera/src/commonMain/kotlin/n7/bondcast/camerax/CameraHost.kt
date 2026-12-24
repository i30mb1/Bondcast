package n7.bondcast.camerax

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Что текущая камера умеет. [generation] меняется с каждой новой камерой (переключение, ребинд):
 * по нему экран заново применяет экспозицию, AE/AWB-лок и ночной режим — новая камера их не помнит.
 */
public data class CameraCapabilities(
    val generation: Int = 0,
    val ready: Boolean = false,
    val lowLightBoost: Boolean = false,
    val exposureRange: IntRange = 0..0,
    val exposureStepEv: Float = 0f,
) {
    val exposureSupported: Boolean get() = ready && exposureRange.first < exposureRange.last
}

/**
 * Камера для экрана эфира: превью и ручное управление. Своя на каждой платформе — CameraX и UVC на
 * Android, AVFoundation на iOS; сам экран эфира общий и знает только этот интерфейс.
 */
public interface CameraHost {

    public val capabilities: StateFlow<CameraCapabilities>

    /** Сцена тёмная — стоит предложить ночной режим. */
    public val nightModeRecommended: StateFlow<Boolean>

    public val pipSupported: StateFlow<Boolean>
    public val pipWanted: StateFlow<Boolean>
    public val pipLayout: StateFlow<PipLayout>

    /**
     * Как с двумя камерами выбирают основную. true — любую, как и с одной: врезку к ней подберут. false — только сторону
     * ([setPipMainIsBack]): отдельных тыловых объективов система не отдаёт.
     */
    public val pipMainIsAnyCamera: Boolean get() = false

    /** Почему вторая камера выключилась или не включилась; null — сказать нечего. */
    public val pipNotice: StateFlow<PipNotice?> get() = NO_PIP_NOTICE
    public val stabilizationSupported: StateFlow<Boolean>
    public val stabilizationWanted: StateFlow<Boolean>
    public val stabilizationActive: StateFlow<Boolean>
    public val noiseReductionSupported: StateFlow<Boolean>
    public val noiseReductionWanted: StateFlow<Boolean>

    public fun setPipWanted(value: Boolean)
    public fun setPipLayout(layout: PipLayout)
    public fun setPipMainIsBack(value: Boolean)
    public fun setStabilizationWanted(value: Boolean)
    public fun setNoiseReductionWanted(value: Boolean)
    public fun setAeAwbLock(locked: Boolean)
    public fun setLowLightBoost(enabled: Boolean)
    public fun setExposureIndex(index: Int)

    /**
     * Превью камеры [cameraId], вписанное в кадр эфира с соотношением [aspectRatio] — стример видит
     * ровно то, что уходит зрителям. [gesturesEnabled] — фокус по тапу и зум щипком (в PiP выключены:
     * жест нужен для перетаскивания врезки). Пока превью на экране, экран не гаснет.
     */
    @Composable
    public fun Preview(cameraId: String?, aspectRatio: Float, gesturesEnabled: Boolean, modifier: Modifier)
}

private val NO_PIP_NOTICE: StateFlow<PipNotice?> = MutableStateFlow(null)
