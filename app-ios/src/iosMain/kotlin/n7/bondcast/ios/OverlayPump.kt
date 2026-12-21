package n7.bondcast.ios

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.settings.StreamSettings

/**
 * Два раза в секунду рисует оверлеи эфира в картинку и отдаёт мосту — на iOS их нельзя рисовать
 * прямо в кадр камеры, как на Android, поэтому слой идёт поверх. Чаще не нужно: шаги меняются
 * медленно, а каждая картинка — это ещё одна текстура в GPU.
 */
internal class OverlayPump(
    private val bridge: MediaBridge,
    compositor: OverlayCompositor,
    private val settings: StateFlow<StreamSettings?>,
) {
    // рендерер не потокобезопасен — один поток на всё
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val renderer = OverlayImageRenderer(compositor)

    fun start() {
        scope.launch {
            var shown = false
            while (isActive) {
                val current = settings.value
                val layer = current?.let { runCatching { renderer.render(it.width, it.height) }.onFailure { e -> Log.w(TAG, "оверлей не нарисовался: $e") }.getOrNull() }
                if (layer != null) {
                    bridge.setOverlay(layer.image, layer.left, layer.top)
                    shown = true
                } else if (shown) {
                    // оверлеи выключили — убираем слой один раз и дальше молчим
                    bridge.setOverlay(null, 0, 0)
                    shown = false
                }
                delay(PERIOD_MS)
            }
        }
    }

    private companion object {
        const val TAG = "Overlay"
        const val PERIOD_MS = 500L
    }
}
