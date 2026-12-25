package n7.bondcast.faces

/** Последние кадры камеры в видеопамяти: [FrameDelay] говорит, какой из них показать. */
internal class HeldFrames(private val slots: FrameSlots) {

    private val times = LongArray(SLOTS)
    private var width = 0
    private var height = 0
    private var made = 0
    private var count = 0

    /** По две картинки за вызов: все сразу камера заметит. @return всё готово. */
    fun prepare(newWidth: Int, newHeight: Int): Boolean {
        if (newWidth != width || newHeight != height) {
            release()
            width = newWidth
            height = newHeight
        }
        repeat(2) { if (made < SLOTS) slots.make(made++, width, height) }
        return made == SLOTS
    }

    fun put(frame: ArtFrame) {
        val slot = count++ % SLOTS
        times[slot] = frame.timeNs
        slots.put(slot, frame.picture)
    }

    /** Старый кадр туда же, куда шёл [now]. @param back сколько кадров назад; 0 — только что положенный. */
    fun behind(back: Int, now: ArtFrame): ArtFrame {
        val slot = (count - 1 - back.coerceAtMost(count - 1)) % SLOTS
        return ArtFrame(slots.picture(slot), now.output, times[slot])
    }

    /** Старые кадры прошлого показа. */
    fun clear() {
        count = 0
    }

    fun release() {
        slots.release()
        width = 0
        height = 0
        made = 0
        count = 0
    }

    companion object {
        /** Самый старый из показываемых и тот, что кладём сейчас. */
        const val SLOTS = FrameDelay.MOST + 1
    }
}
