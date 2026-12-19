package n7.bondcast.camerax

import androidx.camera.core.SurfaceRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public object CameraXPreviewBus {

    private val _request = MutableStateFlow<SurfaceRequest?>(null)
    public val request: StateFlow<SurfaceRequest?> = _request.asStateFlow()

    /**
     * Экран эфира снова виден или сменил размер: прежняя поверхность мертва, просим новую. Камера
     * при этом не перезапускается — кадр экрана раздаёт GL-проход эффекта, меняется только его выход.
     */
    fun onScreenShown() {
        _request.value?.takeIf { it.isServiced }?.invalidate()
    }

    fun offerRequest(value: SurfaceRequest?) {
        _request.value = value
    }
}
