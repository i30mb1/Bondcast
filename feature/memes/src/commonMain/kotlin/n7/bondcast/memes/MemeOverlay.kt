package n7.bondcast.memes

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.StreamOverlay
import n7.bondcast.settings.MemePlace
import kotlin.concurrent.Volatile

/** Картинка мема в кадре. Рисуется на потоке камеры: ничего не ждёт и не выделяет памяти под картинку. */
internal class MemeOverlay(
    private val ring: FrameRing,
    private val clock: MemeClock,
    private val time: NanoTime,
    /** Спрашиваем на каждом кадре: место меняют, пока мем играет. */
    private val place: () -> MemePlace,
) : StreamOverlay {

    private val picture = OverlaySize(ring.width, ring.height)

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
        val at = bounds(frame.uprightSize)
        val left = frame.uprightLeft
        val top = frame.uprightTop
        try {
            frame.canvas.drawPicture(slot.picture, left + at.left, top + at.top, left + at.right, top + at.bottom)
        } finally {
            ring.release(slot)
        }
        if (firstDrawnAt == 0L) firstDrawnAt = time.now()
    }

    override fun bounds(size: OverlaySize): OverlayRect = place().rect(picture, size)

    private companion object {
        const val LOOK_AGAIN_MS = 50L
    }
}
