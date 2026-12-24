package n7.bondcast.memes

import n7.bondcast.overlay.OverlayPicture
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Готовые кадры мема. Пишет один поток распаковки, читают потоки камеры: при смене камеры их недолго два.
 *
 * Никто никого не ждёт. Писатель сначала снимает кадр с показа и только потом смотрит, рисует ли его кто-нибудь; читатель
 * сначала говорит «рисую» и только потом смотрит, на показе ли кадр. Поэтому кадр, который рисуют, не перезапишут.
 */
internal class FrameRing(val width: Int, val height: Int, blank: () -> OverlayPicture) {

    class Slot(val picture: OverlayPicture) {
        /** С какой миллисекунды мема показывать кадр; [EMPTY] — не показывать. */
        internal val start = AtomicLong(EMPTY)
        internal val readers = AtomicInt(0)
    }

    private val slots = Array(SIZE) { Slot(blank()) }

    /** Кадр для [positionMs], не успели — прошлый. Вернуть через [release]. null — кадров ещё нет. */
    fun acquire(positionMs: Long): Slot? {
        for (attempt in 0 until SIZE) {
            val slot = shown(positionMs) ?: return null
            slot.readers.incrementAndFetch()
            if (slot.start.load() != EMPTY) return slot
            slot.readers.decrementAndFetch()
        }
        return null
    }

    fun release(slot: Slot) {
        slot.readers.decrementAndFetch()
    }

    /** Место под следующий кадр: пустое или уже отыгравшее. null — всё занято нужными кадрами. */
    fun vacate(positionMs: Long): Slot? {
        val shown = shown(positionMs)
        val shownStart = shown?.start?.load() ?: EMPTY
        for (slot in slots) {
            val start = slot.start.load()
            if (slot === shown || start != EMPTY && start > shownStart) continue
            slot.start.store(EMPTY)
            if (slot.readers.load() == 0) return slot
        }
        return null
    }

    fun publish(slot: Slot, startMs: Long) = slot.start.store(startMs)

    /** Начало ближайшего кадра после того, что на экране; null — впереди ничего не готово. */
    fun nextStart(positionMs: Long): Long? {
        val shownStart = shown(positionMs)?.start?.load() ?: return null
        var next = Long.MAX_VALUE
        for (slot in slots) {
            val start = slot.start.load()
            if (start > shownStart && start < next) next = start
        }
        return next.takeIf { it != Long.MAX_VALUE }
    }

    fun clear() {
        for (slot in slots) slot.start.store(EMPTY)
    }

    /** Самый поздний из начавшихся. Ни один не начался — ближайший будущий: часы звука могли чуть отступить. */
    private fun shown(positionMs: Long): Slot? {
        var best: Slot? = null
        var bestStart = EMPTY
        for (slot in slots) {
            val start = slot.start.load()
            if (start == EMPTY) continue
            val isBetter = when {
                best == null -> true
                start <= positionMs -> bestStart > positionMs || start > bestStart
                else -> bestStart > positionMs && start < bestStart
            }
            if (isBetter) {
                best = slot
                bestStart = start
            }
        }
        return best
    }

    private companion object {
        const val SIZE = 4
        const val EMPTY = -1L
    }
}
