package n7.bondcast.camerax

import androidx.camera.core.SurfaceRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public object CameraXPreviewBus {

    private val _request = MutableStateFlow<SurfaceRequest?>(null)
    public val request: StateFlow<SurfaceRequest?> = _request.asStateFlow()

    private var owner: Any? = null
    private var renew: () -> Unit = {}

    /**
     * Экран эфира снова виден или сменил размер: прежняя поверхность мертва, просим новую. Камера
     * при этом не перезапускается — кадр экрана раздаёт GL-проход эффекта, меняется только его выход.
     *
     * Не `SurfaceRequest.invalidate()`: при двух превью в сессии CameraX после него подключает
     * прежнюю, уже закрытую поверхность, и превью замирает до смены камеры.
     */
    fun onScreenShown() {
        if (_request.value?.isServiced == true) renew()
    }

    /** @param renew попросить у камеры новую поверхность взамен этой. */
    @Synchronized
    fun offer(source: Any, request: SurfaceRequest, renew: () -> Unit) {
        owner = source
        this.renew = renew
        _request.value = request
    }

    /** Источник закончил. При смене камеры старый делает это уже после того, как новый отдал своё превью. */
    @Synchronized
    fun clear(source: Any) {
        if (owner !== source) return
        owner = null
        renew = {}
        _request.value = null
    }
}
