package n7.bondcast.camerax

import androidx.annotation.MainThread
import androidx.camera.core.SurfaceRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** @param upsideDown телефон перевернули уже после сборки камеры, и кадр надо развернуть при показе. */
public data class ScreenPicture(public val request: SurfaceRequest, public val upsideDown: Boolean)

/** Выход камеры на экран. Включается и выключается на ходу, сама камера при этом не перезапускается. */
internal interface ScreenOutput {

    /** Попросить у экрана новую поверхность взамен прежней и рисовать в неё. */
    fun show()

    /** Перестать рисовать для экрана. */
    fun hide()
}

public object CameraXPreviewBus {

    private val _picture = MutableStateFlow<ScreenPicture?>(null)
    public val picture: StateFlow<ScreenPicture?> = _picture.asStateFlow()

    private val switch = ScreenSwitch()

    /**
     * Картинку на экране стало видно или она сменила размер: прежняя поверхность мертва, просим новую.
     *
     * Не `SurfaceRequest.invalidate()`: при двух превью в сессии CameraX после него подключает
     * прежнюю, уже закрытую поверхность, и превью замирает до смены камеры.
     */
    @MainThread
    internal fun onScreenShown(): Unit = switch.onShown()

    /**
     * Экран погас, приложение свернули или картинку выключили. Без этого CameraX рисовала бы превью дальше, в поверхность,
     * которую никто не видит, — и как раз тогда, когда телефон пытаются остудить.
     */
    @MainThread
    internal fun onScreenHidden(): Unit = switch.onHidden()

    /** Телефон перевернули: показывать кадр надо иначе, а способ показа меняется только вместе с поверхностью. */
    @MainThread
    internal fun onTurned(source: Any): Unit = switch.onTurned(source)

    /** Источник собирает камеру: его [output] теперь и есть картинка на экране. */
    @MainThread
    internal fun attach(source: Any, output: ScreenOutput): Unit = switch.attach(source, output)

    internal fun offer(source: Any, picture: ScreenPicture) {
        if (switch.isOwner(source)) _picture.value = picture
    }

    /** Источник закончил. При смене камеры старый делает это уже после того, как новый собрал свою. */
    internal fun clear(source: Any) {
        if (switch.detach(source)) _picture.value = null
    }
}
