package n7.bondcast.faces

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import n7.bondcast.overlay.OverlayFrame
import n7.bondcast.overlay.OverlayRect
import n7.bondcast.overlay.OverlaySize
import n7.bondcast.overlay.StreamOverlay

/**
 * Эффект в кадре эфира. Рисуется на потоке камеры, а лица приходят из другого потока через [tracker].
 *
 * @param frameTime время рисуемого кадра в наносекундах — те же часы, что у лиц.
 */
public class FaceEffectOverlay(
    private val tracker: FaceTracker,
    private val frameTime: () -> Long,
) : StreamOverlay {

    private class Show(val effect: FaceEffect, val target: FaceTarget, val number: Int)

    private val show = MutableStateFlow<Show?>(null)

    // только поток рисования
    private var played: Show? = null
    private var player: EffectPlayer? = null
    private var playerSize: OverlaySize? = null
    private var lastFrame = 0L
    private var mainId: Int? = null

    public val isPlaying: Boolean get() = show.value != null

    /** Сыграть [effect]; прежний, если ещё шёл, сразу сменится. */
    public fun play(effect: FaceEffect, target: FaceTarget) {
        show.value = Show(effect, target, (show.value?.number ?: 0) + 1)
    }

    public fun stop() {
        show.value = null
    }

    override val changes: Flow<Unit> = flow {
        while (true) {
            show.first { it != null }
            while (show.value != null) {
                emit(Unit)
                delay(FRAME_MS)
            }
            // последний раз — чтобы убрать картинку
            emit(Unit)
        }
    }

    /** На iPhone границы спрашивают до рисования и с пустыми рисовать не зовут, поэтому шаг эффекта делается уже здесь. */
    override fun bounds(size: OverlaySize): OverlayRect? = advance(size)?.area ?: NOTHING

    override fun draw(frame: OverlayFrame) {
        advance(frame.uprightSize)?.draw(frame.canvas, frame.uprightLeft, frame.uprightTop)
    }

    /** Довести эффект до нынешнего кадра. Второй раз за кадр ничего не меняет; null — рисовать нечего. */
    private fun advance(size: OverlaySize): EffectPlayer? {
        val now = show.value
        if (now == null) {
            forget()
            return null
        }
        val time = frameTime()
        if (played !== now || playerSize != size) {
            forget()
            played = now
            playerSize = size
            player = EffectPlayer(now.effect, size.width, size.height)
            // первый шаг нужен сразу: до него у эффекта нет ни капли и границ
            lastFrame = time - FIRST_STEP_NS
        }
        val player = player ?: return null
        if (time - lastFrame >= SAME_FRAME_NS) {
            player.step((time - lastFrame) / 1e9f, chosen(tracker.at(time), now.target))
            lastFrame = time
        }
        if (!player.isOver) return player
        show.compareAndSet(now, null)
        return null
    }

    private fun chosen(faces: List<Face>, target: FaceTarget): List<Face> {
        if (target == FaceTarget.ALL) return faces.take(MAX_FACES)
        // главный — самый крупный, но пока он в кадре, эффект не перескакивает на того, кто подошёл ближе
        val main = faces.firstOrNull { it.id == mainId } ?: faces.firstOrNull()
        mainId = main?.id
        return listOfNotNull(main)
    }

    private fun forget() {
        played = null
        player = null
        mainId = null
    }

    private companion object {
        const val MAX_FACES = 4
        const val FRAME_MS = 33L
        const val FIRST_STEP_NS = 16_000_000L
        const val SAME_FRAME_NS = 4_000_000L
        val NOTHING = OverlayRect(0f, 0f, 0f, 0f)
    }
}
