package n7.bondcast.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import n7.bondcast.camerax.CameraPair
import n7.bondcast.camerax.OpenedCameras
import n7.bondcast.camerax.PipLayout
import n7.bondcast.camerax.PreviewMirror
import n7.bondcast.camerax.insetRect
import n7.bondcast.logging.Log
import n7.bondcast.stream.CameraOption
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceDiscoverySession
import platform.AVFoundation.AVCaptureDevicePositionUnspecified
import platform.AVFoundation.AVCaptureDeviceTypeBuiltInTelephotoCamera
import platform.AVFoundation.AVCaptureDeviceTypeBuiltInUltraWideCamera
import platform.AVFoundation.AVCaptureDeviceTypeBuiltInWideAngleCamera
import platform.AVFoundation.AVCaptureMultiCamSession
import platform.AVFoundation.AVMediaTypeVideo
import kotlin.coroutines.resume

/**
 * Две камеры сразу: одна на весь кадр, вторая врезкой прямо в нём.
 *
 * Отдельно от [MediaBridge], как и [BridgeLiveResize]: мост может этого не уметь — тогда второй камеры на экране нет.
 */
public interface BridgeSecondCamera {

    /**
     * Открыть [mainId] на весь кадр и [insetId] врезкой; null — одну основную. Вдвоём не вышло — открывает одну и отвечает
     * `hasInset = false`. Можно и посреди эфира: соединение остаётся, картинка и звук замирают около половины секунды.
     *
     * @param done ровно один раз: ошибка основной камеры (null — открыта) и открыта ли вторая
     */
    public fun openCameras(mainId: String, insetId: String?, done: (error: String?, hasInset: Boolean) -> Unit)

    /** Показать или спрятать врезку, не трогая сеанс. Помнится и для пары, которую откроют потом. */
    public fun setInsetShown(shown: Boolean)

    /** Место врезки в долях кадра; пиксели — [InsetRules.place]. Зовут на каждое движение пальца. */
    public fun setInsetPlace(offsetX: Float, offsetY: Float, scale: Float)

    /** Эфир начали или завершили; между попытками переподключиться он не кончается. От этого зависит, зеркалить ли превью. */
    public fun setOnAir(onAir: Boolean)

    /** Вторая камера пропала сама: её отобрала система или сеанс упал. Эфир идёт с одной. */
    public fun setOnInsetLost(listener: () -> Unit)
}

/** Место врезки в кадре, в пикселях. */
public class BridgeInsetRect(public val left: Int, public val top: Int, public val width: Int, public val height: Int)

/** Общие правила врезки для Swift: сам он их не решает. */
public object InsetRules {
    public fun place(offsetX: Float, offsetY: Float, scale: Float, frameWidth: Int, frameHeight: Int): BridgeInsetRect =
        PipLayout(offsetX, offsetY, scale).insetRect(frameWidth, frameHeight).let { BridgeInsetRect(it.left, it.top, it.width, it.height) }

    private val mirror = PreviewMirror()

    /** Зеркалить ли превью. Помнит прошлые ответы, поэтому звать из одного потока. */
    public fun mirrorsPreview(mainIsFront: Boolean, insetShown: Boolean, overlayShown: Boolean, onAir: Boolean): Boolean =
        mirror.isOn(mainIsFront, insetShown, overlayShown, onAir)
}

/** Камеры iPhone и iPad парой поверх моста. Кто с кем работает, знает система: от модели к модели это разное. */
@OptIn(ExperimentalForeignApi::class)
internal class BridgeCameraPair(private val bridge: MediaBridge) : CameraPair {

    private val second = bridge as? BridgeSecondCamera

    private val pairs: List<Set<String>> by lazy {
        if (second == null || !AVCaptureMultiCamSession.multiCamSupported) return@lazy emptyList()
        AVCaptureDeviceDiscoverySession.discoverySessionWithDeviceTypes(
            listOf(
                AVCaptureDeviceTypeBuiltInWideAngleCamera,
                AVCaptureDeviceTypeBuiltInUltraWideCamera,
                AVCaptureDeviceTypeBuiltInTelephotoCamera,
            ),
            AVMediaTypeVideo,
            AVCaptureDevicePositionUnspecified,
        ).supportedMultiCamDeviceSets.map { set ->
            (set as Set<*>).mapNotNull { (it as? AVCaptureDevice)?.uniqueID }.toSet()
        }
    }

    override fun cameras(): List<CameraOption> = bridge.cameras().map { CameraOption(it.id, it.label, it.isFront) }

    override fun canPair(mainId: String, insetId: String): Boolean = pairs.any { mainId in it && insetId in it }

    override suspend fun open(mainId: String, insetId: String?): OpenedCameras {
        val opened = suspendCancellableCoroutine { cont ->
            val bridgeOfTwo = second
            if (bridgeOfTwo == null) {
                bridge.selectCamera(mainId) { if (cont.isActive) cont.resume(OpenedCameras(it, hasInset = false)) }
            } else {
                bridgeOfTwo.openCameras(mainId, insetId) { error, hasInset -> if (cont.isActive) cont.resume(OpenedCameras(error, hasInset)) }
            }
        }
        if (insetId != null) Log.i(TAG, "вторая камера ${if (opened.hasInset) "открыта" else "не открылась"}")
        return opened
    }

    override fun showInset(shown: Boolean) {
        second?.setInsetShown(shown)
    }

    override fun placeInset(layout: PipLayout) {
        second?.setInsetPlace(layout.offsetX, layout.offsetY, layout.scale)
    }

    fun setOnAir(onAir: Boolean) {
        second?.setOnAir(onAir)
    }

    fun setOnLost(listener: () -> Unit) {
        second?.setOnInsetLost {
            Log.w(TAG, "вторая камера пропала")
            listener()
        }
    }

    private companion object {
        const val TAG = "StreamCamera"
    }
}
