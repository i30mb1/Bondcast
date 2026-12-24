package n7.bondcast.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.autoreleasepool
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
 * Рисует оверлеи эфира на свой холст и отдаёт мосту — на iOS их нельзя рисовать прямо в кадр камеры, как на Android.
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

    @OptIn(BetaInteropApi::class)
    fun start() {
        scope.launch {
            val size = settings.map { it?.let { s -> s.width to s.height } }.distinctUntilChanged()
            combine(size, compositor.changes) { frame, _ -> frame }.conflate().collect { frame ->
                // во время мема кадров два десятка в секунду: временные объекты системы отпускаем сразу
                autoreleasepool { show(frame) }
                // чаще кадров камеры рисовать незачем
                delay(PAUSE_MS)
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun show(frame: Pair<Int, Int>?) {
        val layer = frame?.let { (width, height) ->
            runCatching { renderer.render(width, height) }.onFailure { Log.w(TAG, "оверлей не нарисовался: $it") }.getOrNull()
        }
        bridge.setOverlay(
            pixels = layer?.pixels,
            rowBytes = layer?.rowBytes ?: 0,
            width = layer?.width ?: 0,
            height = layer?.height ?: 0,
            left = layer?.left ?: 0,
            top = layer?.top ?: 0,
            frameWidth = frame?.first ?: 0,
            frameHeight = frame?.second ?: 0,
        )
    }

    private companion object {
        const val TAG = "Overlay"
        const val PAUSE_MS = 30L
    }
}
