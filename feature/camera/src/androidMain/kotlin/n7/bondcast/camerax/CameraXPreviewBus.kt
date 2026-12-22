package n7.bondcast.camerax

import androidx.camera.core.SurfaceRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** @param upsideDown телефон перевернули уже после сборки камеры, и кадр надо развернуть при показе. */
public data class ScreenPicture(public val request: SurfaceRequest, public val upsideDown: Boolean)

public object CameraXPreviewBus {

    private val _picture = MutableStateFlow<ScreenPicture?>(null)
    public val picture: StateFlow<ScreenPicture?> = _picture.asStateFlow()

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
        if (_picture.value?.request?.isServiced == true) renew()
    }

    /** Телефон перевернули: показывать кадр надо иначе, а способ показа меняется только вместе с поверхностью. */
    fun onTurned(source: Any) {
        if (owner === source) renew()
    }

    /** @param renew попросить у камеры новую поверхность взамен этой. */
    @Synchronized
    fun offer(source: Any, picture: ScreenPicture, renew: () -> Unit) {
        owner = source
        this.renew = renew
        _picture.value = picture
    }

    /** Источник закончил. При смене камеры старый делает это уже после того, как новый отдал своё превью. */
    @Synchronized
    fun clear(source: Any) {
        if (owner !== source) return
        owner = null
        renew = {}
        _picture.value = null
    }
}
