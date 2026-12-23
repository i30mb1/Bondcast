package n7.bondcast.overlay

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/**
 * Регистрация — из UI-потока, отрисовка — из потока камеры. Список неизменяемый и меняется целиком
 * заменой ссылки: поток камеры берёт снимок без блокировок и не ждёт UI.
 */
internal class OverlayCompositorImpl : OverlayCompositor {

    private val entries = MutableStateFlow<List<Entry>>(emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    override val changes: Flow<Unit> = entries.flatMapLatest { list -> list.map { it.overlay.changes }.merge().onStart { emit(Unit) } }

    override fun register(overlay: StreamOverlay, z: Int) {
        entries.update { list -> if (list.any { it.overlay === overlay }) list else (list + Entry(overlay, z)).sortedBy { it.z } }
    }

    override fun unregister(overlay: StreamOverlay) {
        entries.update { list -> list.filterNot { it.overlay === overlay } }
    }

    override fun hasOverlays(): Boolean = entries.value.isNotEmpty()

    override fun drawAll(frame: OverlayFrame) {
        val snapshot = entries.value
        for (i in snapshot.indices) snapshot[i].overlay.draw(frame)
    }

    override fun boundsAll(size: OverlaySize): OverlayRect? {
        val snapshot = entries.value
        var result: OverlayRect? = null
        for (i in snapshot.indices) {
            // один не знает своих границ — общего прямоугольника нет, слой пойдёт во весь кадр
            val rect = snapshot[i].overlay.bounds(size) ?: return null
            result = result?.union(rect) ?: rect
        }
        return result
    }

    private class Entry(val overlay: StreamOverlay, val z: Int)
}
