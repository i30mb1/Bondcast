package n7.bondcast.ios

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log
import n7.bondcast.overlay.OverlayCompositor
import n7.bondcast.overlay.OverlayImageRenderer
import n7.bondcast.settings.StreamSettings

/**
 * Рисует оверлеи эфира в картинку и отдаёт мосту — на iOS их нельзя рисовать прямо в кадр камеры, как на Android.
 *
 * Только по делу: сменилось число, место или размер кадра. Пока рамку тащат, она идёт за пальцем, а в покое работы нет.
 */
internal class OverlayPump(
    private val bridge: MediaBridge,
    private val compositor: OverlayCompositor,
    private val settings: StateFlow<StreamSettings?>,
) {
    // рендерер не потокобезопасен — один поток на всё
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val renderer = OverlayImageRenderer(compositor)

    fun start() {
        scope.launch {
            val size = settings.map { it?.let { s -> s.width to s.height } }.distinctUntilChanged()
            combine(size, compositor.changes) { frame, _ -> frame }.conflate().collect { frame ->
                val layer = frame?.let { (width, height) ->
                    runCatching { renderer.render(width, height) }.onFailure { Log.w(TAG, "оверлей не нарисовался: $it") }.getOrNull()
                }
                bridge.setOverlay(layer?.image, layer?.left ?: 0, layer?.top ?: 0, frame?.first ?: 0, frame?.second ?: 0)
                // чаще кадров камеры рисовать незачем
                delay(PAUSE_MS)
            }
        }
    }

    private companion object {
        const val TAG = "Overlay"
        const val PAUSE_MS = 30L
    }
}
