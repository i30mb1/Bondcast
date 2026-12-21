package n7.bondcast.overlay

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Регистрация — из UI-потока, отрисовка — из потока камеры. Список неизменяемый и меняется целиком
 * заменой ссылки: поток камеры берёт снимок без блокировок и не ждёт UI.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class OverlayCompositorImpl : OverlayCompositor {

    private val entries = AtomicReference<List<Entry>>(emptyList())

    override fun register(overlay: StreamOverlay, z: Int) {
        update { list -> if (list.any { it.overlay === overlay }) list else (list + Entry(overlay, z)).sortedBy { it.z } }
    }

    override fun unregister(overlay: StreamOverlay) {
        update { list -> list.filterNot { it.overlay === overlay } }
    }

    override fun hasOverlays(): Boolean = entries.load().isNotEmpty()

    override fun drawAll(frame: OverlayFrame) {
        val snapshot = entries.load()
        for (i in snapshot.indices) snapshot[i].overlay.draw(frame)
    }

    override fun boundsAll(size: OverlaySize): OverlayRect? {
        val snapshot = entries.load()
        var result: OverlayRect? = null
        for (i in snapshot.indices) {
            // один не знает своих границ — общего прямоугольника нет, слой пойдёт во весь кадр
            val rect = snapshot[i].overlay.bounds(size) ?: return null
            result = result?.union(rect) ?: rect
        }
        return result
    }

    private inline fun update(transform: (List<Entry>) -> List<Entry>) {
        while (true) {
            val current = entries.load()
            val next = transform(current)
            if (next === current || entries.compareAndSet(current, next)) return
        }
    }

    private class Entry(val overlay: StreamOverlay, val z: Int)
}
