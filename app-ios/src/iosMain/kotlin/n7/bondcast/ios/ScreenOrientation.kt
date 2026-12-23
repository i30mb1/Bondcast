package n7.bondcast.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import n7.bondcast.camerax.HeldScreen
import n7.bondcast.camerax.TopTo
import n7.bondcast.logging.Log
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTimer
import platform.QuartzCore.CACurrentMediaTime
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceOrientation
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationMask
import platform.UIKit.UIInterfaceOrientationMaskAll
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIInterfaceOrientationMaskLandscapeLeft
import platform.UIKit.UIInterfaceOrientationMaskLandscapeRight
import platform.UIKit.UIInterfaceOrientationMaskPortrait
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.UIWindowSceneGeometryPreferencesIOS
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations

/**
 * Как стоит экран и каким боком класть кадр.
 *
 * Замок ориентации айфона — то, что на Android делает `requestedOrientation`: настройки и сканер вертикальные, эфир
 * горизонтальный. На iPad замка нет, окно там бывает любым.
 *
 * Бок телефона узнаём у датчика ускорения, решает [HeldScreen]: `UIDevice.orientation` при замке поворота в Пункте
 * управления не меняется, и перевёрнутый телефон снимал бы вверх ногами. Разрешения датчик не просит.
 *
 * Только с главного потока.
 */
internal object ScreenOrientation {

    private const val TAG = "ScreenOrientation"
    private const val TICK_S = 0.2

    private val isPad get() = UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad

    private val motion = CMMotionManager()
    private val held = HeldScreen()
    private var onFrameTop: (TopTo) -> Unit = {}
    private var frameTop: TopTo? = null

    private var portrait = false
    private var allowed: UIInterfaceOrientationMask = UIInterfaceOrientationMaskLandscape

    /** Что сейчас разрешено — спрашивает система через AppDelegate. */
    val supported: UIInterfaceOrientationMask get() = if (isPad) UIInterfaceOrientationMaskAll else allowed

    /** @param onFrameTop каким боком класть кадр: сразу, как станет известно, и на каждой смене. */
    @OptIn(ExperimentalForeignApi::class)
    fun start(onFrameTop: (TopTo) -> Unit) {
        this.onFrameTop = onFrameTop
        if (motion.accelerometerAvailable) {
            motion.accelerometerUpdateInterval = TICK_S
            motion.startAccelerometerUpdatesToQueue(NSOperationQueue.mainQueue) { data, _ ->
                data?.acceleration?.useContents { apply(held.see(x, y, z, screenTop(), nowMs())) }
            }
        } else {
            // симулятор: датчика нет, а повороты там без замка
            UIDevice.currentDevice.beginGeneratingDeviceOrientationNotifications()
            NSTimer.scheduledTimerWithTimeInterval(TICK_S, repeats = true) { _ -> apply(held.see(deviceTop(), screenTop(), nowMs())) }
        }
    }

    fun request(portrait: Boolean) {
        if (isPad || portrait == this.portrait) return
        this.portrait = portrait
        // Горизонталь — сперва одна сторона, а не обе: иначе система берёт свою и следом
        // переворачивает экран на нужную — два поворота вместо одного.
        turn(if (portrait) UIInterfaceOrientationMaskPortrait else maskOf(held.top ?: TopTo.LEFT))
    }

    /** Экран встал горизонтально: можно снова переворачивать его вслед за телефоном. */
    fun onLandscape() {
        if (isPad || portrait || allowed == UIInterfaceOrientationMaskLandscape) return
        allowed = UIInterfaceOrientationMaskLandscape
        applyAllowed(windowScene())
    }

    private fun apply(turnTo: TopTo?) {
        val top = held.top
        if (top != null && top != frameTop) {
            frameTop = top
            onFrameTop(top)
        }
        if (turnTo == null || isPad || portrait) return
        // раз система сама не повернула, дальше тоже поворачиваем мы: разреши обе стороны, и она вернула бы экран назад
        Log.i(TAG, "экран за телефоном не пошёл, поворачиваем: верх $turnTo")
        turn(maskOf(turnTo))
    }

    private fun turn(mask: UIInterfaceOrientationMask) {
        val scene = windowScene()
        allowed = mask
        applyAllowed(scene)
        scene?.requestGeometryUpdateWithPreferences(UIWindowSceneGeometryPreferencesIOS(interfaceOrientations = mask)) { error ->
            Log.w(TAG, "система не повернула экран: ${error?.localizedDescription}")
        }
    }

    private fun applyAllowed(scene: UIWindowScene?) {
        scene?.windows?.filterIsInstance<UIWindow>()?.forEach { it.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
    }

    /** Как стоит экран. «Лево» и «право» у телефона и экрана противоположны. */
    private fun screenTop(): TopTo? {
        val scene = windowScene()?.takeIf { it.activationState == UISceneActivationStateForegroundActive } ?: return null
        return when (scene.interfaceOrientation) {
            UIInterfaceOrientationLandscapeRight -> TopTo.LEFT
            UIInterfaceOrientationLandscapeLeft -> TopTo.RIGHT
            else -> null
        }
    }

    private fun deviceTop(): TopTo? = when (UIDevice.currentDevice.orientation) {
        UIDeviceOrientation.UIDeviceOrientationLandscapeLeft -> TopTo.LEFT
        UIDeviceOrientation.UIDeviceOrientationLandscapeRight -> TopTo.RIGHT
        else -> null
    }

    private fun maskOf(top: TopTo): UIInterfaceOrientationMask =
        if (top == TopTo.LEFT) UIInterfaceOrientationMaskLandscapeRight else UIInterfaceOrientationMaskLandscapeLeft

    private fun nowMs(): Long = (CACurrentMediaTime() * 1_000).toLong()

    private fun windowScene(): UIWindowScene? =
        UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().firstOrNull()
}
