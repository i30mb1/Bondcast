package n7.bondcast.memes

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.StreamOverlay
import kotlin.concurrent.Volatile

/** Картинка мема в кадре. Рисуется на потоке камеры: ничего не ждёт и ничего не выделяет. */
internal class MemeOverlay(
    private val ring: FrameRing,
    private val clock: MemeClock,
    private val time: NanoTime,
) : StreamOverlay {

    /** Когда картинка впервые попала в кадр; 0 — ещё не попала. */
    @Volatile
    var firstDrawnAt = 0L
        private set

    override val changes: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            val position = clock.positionMs()
            delay(ring.nextStart(position)?.let { it - position }?.coerceIn(1, LOOK_AGAIN_MS) ?: LOOK_AGAIN_MS)
        }
    }

    override fun draw(frame: OverlayFrame) {
        val slot = ring.acquire(clock.positionMs()) ?: return
        val size = frame.uprightSize
        val scale = scale(size)
        val width = ring.width * scale
        val height = ring.height * scale
        val left = frame.uprightLeft + (size.width - width) / 2f
        val top = frame.uprightTop + size.height * TOP
        try {
            frame.canvas.drawPicture(slot.picture, left, top, left + width, top + height)
        } finally {
            ring.release(slot)
        }
        if (firstDrawnAt == 0L) firstDrawnAt = time.now()
    }

    override fun bounds(size: OverlaySize): OverlayRect {
        val scale = scale(size)
        val left = (size.width - ring.width * scale) / 2f
        val top = size.height * TOP
        return OverlayRect(left, top, left + ring.width * scale, top + ring.height * scale)
    }

    private fun scale(size: OverlaySize): Float =
        minOf(size.height * MAX_HEIGHT / ring.height, size.width * MAX_WIDTH / ring.width)

    private companion object {
        const val TOP = 0.05f
        const val MAX_HEIGHT = 0.45f
        const val MAX_WIDTH = 0.8f
        const val LOOK_AGAIN_MS = 50L
    }
}
