package n7.bondcast.ios

import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusDenied
import platform.AVFoundation.AVAuthorizationStatusRestricted
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaType
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.UIKit.UIApplicationOpenSettingsURLString
import kotlin.coroutines.resume

/** Камера и микрофон — без них эфира нет, как на Android (CAMERA + RECORD_AUDIO). */
internal object MediaPermissions {

    val SETTINGS_URL: String = UIApplicationOpenSettingsURLString

    private val types: List<AVMediaType> = listOf(AVMediaTypeVideo, AVMediaTypeAudio)

    fun granted(): Boolean = types.all { AVCaptureDevice.authorizationStatusForMediaType(it) == AVAuthorizationStatusAuthorized }

    /** Отказал раньше — системный вопрос больше не появится. */
    fun denied(): Boolean = types.any {
        val status = AVCaptureDevice.authorizationStatusForMediaType(it)
        status == AVAuthorizationStatusDenied || status == AVAuthorizationStatusRestricted
    }

    /** Спрашивает по очереди камеру и микрофон; true — выдано всё. */
    suspend fun request(): Boolean {
        for (type in types) {
            if (AVCaptureDevice.authorizationStatusForMediaType(type) == AVAuthorizationStatusAuthorized) continue
            val ok = suspendCancellableCoroutine { cont ->
                AVCaptureDevice.requestAccessForMediaType(type) { allowed -> if (cont.isActive) cont.resume(allowed) }
            }
            if (!ok) return false
        }
        return true
    }
}
