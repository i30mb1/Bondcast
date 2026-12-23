package n7.bondcast.camerax

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import android.view.OrientationEventListener
import android.view.Surface
import io.github.thibaultbee.streampack.core.elements.utils.extensions.isNaturalToPortrait

/**
 * Каким горизонтальным боком держат телефон.
 *
 * Экран эфира горизонтальный в обе стороны (sensorLandscape), а камера привязана к корпусу: перевернул телефон — кадр вверх
 * ногами и у зрителя. Слушаем именно дисплей: переворот на 180° конфигурацию активити не меняет, и она о нём не узнаёт.
 * Но последнее слово за датчиком положения ([HeldSide]): погашенный экран не поворачивается, а поверх блокировки он может
 * встать не тем боком и так остаться.
 */
internal class LandscapeSide(
    private val context: Context,
    private val handler: Handler,
    private val onChanged: () -> Unit,
) : DisplayManager.DisplayListener {

    private val displays = context.getSystemService(DisplayManager::class.java)
    private var started = false

    /**
     * У телефона натуральная сторона экрана портретная, у планшета горизонтальная. Спрашиваем один раз и при смене экрана (складной
     * раскрыли), а не на каждое показание датчика: каждый вопрос — два предупреждения в журнал, 72 тысячи строк за прогулку.
     */
    private var naturalPortrait = context.isNaturalToPortrait

    private val sensor = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (!started) return
            val side = heldRotation(orientation)?.takeIf { it in landscapeSides(naturalPortrait) }
            if (!held.see(side, SystemClock.uptimeMillis())) return
            handler.postDelayed(settle, HeldSide.STEADY_MS)
            // экран мог повернуться раньше, пока датчик молчал
            turn()
        }
    }

    private val held = HeldSide()
    private val settle = Runnable {
        if (!started) return@Runnable
        held.settle(SystemClock.uptimeMillis())
        turn()
    }

    /** Последний горизонтальный бок. */
    var rotation: Int = landscapeOf(displaySide(), naturalPortrait, last = null)
        private set

    /** Звать из потока [handler], как и [stop]. */
    fun start() {
        if (started) return
        started = true
        naturalPortrait = context.isNaturalToPortrait
        rotation = landscapeOf(displaySide(), naturalPortrait, rotation)
        displays.registerDisplayListener(this, handler)
        sensor.enable()
    }

    fun stop() {
        started = false
        displays.unregisterDisplayListener(this)
        sensor.disable()
        handler.removeCallbacks(settle)
        held.reset()
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY || !started) return
        naturalPortrait = context.isNaturalToPortrait
        turn()
    }

    override fun onDisplayAdded(displayId: Int): Unit = Unit
    override fun onDisplayRemoved(displayId: Int): Unit = Unit

    private fun turn() {
        val now = landscapeOf(held.with(displaySide()), naturalPortrait, rotation)
        if (now == rotation) return
        rotation = now
        onChanged()
    }

    /** Поворот дисплея; null — он погашен или стоит вертикально и о том, как держат телефон, не говорит. */
    private fun displaySide(): Int? = displays.getDisplay(Display.DEFAULT_DISPLAY)
        ?.takeIf { it.state == Display.STATE_ON }?.rotation
        ?.takeIf { it in landscapeSides(naturalPortrait) }
}

/** Повороты, при которых экран горизонтальный. У планшетов натуральная ориентация уже горизонтальная. */
internal fun landscapeSides(naturalPortrait: Boolean): List<Int> =
    if (naturalPortrait) listOf(Surface.ROTATION_90, Surface.ROTATION_270) else listOf(Surface.ROTATION_0, Surface.ROTATION_180)

/** Горизонтальный поворот по повороту [seen]. Он неизвестен или вертикальный — кадр не трогаем, остаётся [last]. */
internal fun landscapeOf(seen: Int?, naturalPortrait: Boolean, last: Int?): Int {
    val sides = landscapeSides(naturalPortrait)
    return seen?.takeIf { it in sides } ?: last?.takeIf { it in sides } ?: sides.first()
}

/**
 * Поворот, которым встал бы экран, по датчику положения: [orientation] — на сколько градусов корпус повёрнут по часовой
 * стрелке, экран при этом поворачивается навстречу. null — телефон плашмя или держат наискосок, гадать не будем.
 */
internal fun heldRotation(orientation: Int): Int? = when (orientation) {
    OrientationEventListener.ORIENTATION_UNKNOWN -> null
    in 0..30, in 330..359 -> Surface.ROTATION_0
    in 60..120 -> Surface.ROTATION_270
    in 150..210 -> Surface.ROTATION_180
    in 240..300 -> Surface.ROTATION_90
    else -> null
}

/**
 * На сколько градусов довернуть кадр, если камера собрана для [bound], а телефон держат как [now]. null — это не переворот:
 * складной раскрыли, и у экрана сменилась натуральная сторона. Доворотом тут не обойтись, камеру надо собрать заново.
 */
internal fun flipDegrees(bound: Int, now: Int): Int? = when ((now - bound + 4) % 4) {
    0 -> 0
    2 -> 180
    else -> null
}
