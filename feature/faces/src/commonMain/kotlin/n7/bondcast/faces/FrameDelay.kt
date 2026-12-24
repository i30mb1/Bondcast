package n7.bondcast.faces

/**
 * На сколько кадров придержать картинку, пока модель ищет лицо на ней. Ответ приходит через один-три кадра; покажи кадр сразу — рот
 * уедет с лица на любом повороте головы.
 *
 * Отставание растёт и тает через кадр: повторённый или пропущенный одиночный кадр глаз не замечает, а замерший эфир — да.
 */
internal class FrameDelay(private val most: Int = MOST) {

    /** Сколько кадров назад показываем сейчас. */
    var lag: Int = 0
        private set
    private var goal = 0
    private var isRest = false
    private var waits = IntArray(SEEN)
    private var seen = 0

    /** @param frames сколько кадров камера прислала после того, на котором лицо уже найдено. */
    fun notice(frames: Int) {
        waits[seen++ % SEEN] = frames
    }

    /** Отставание на весь показ: менять его посреди эффекта — дёргать картинку. */
    fun hold() {
        val count = minOf(seen, SEEN)
        // с кадра, на котором начали: раньше него придержанных ещё нет
        isRest = true
        goal = if (count == 0) USUAL else waits.copyOf(count).also { it.sort() }[count * 3 / 4].plus(SPARE).coerceIn(USUAL, most)
    }

    fun letGo() {
        goal = 0
    }

    /** Раз за кадр камеры. @return сколько кадров назад показать. */
    fun next(): Int {
        if (lag == goal) {
            isRest = false
            return lag
        }
        if (!isRest) lag += if (lag < goal) 1 else -1
        isRest = !isRest
        return lag
    }

    fun clear() {
        lag = 0
        goal = 0
        isRest = false
        seen = 0
    }

    companion object {
        const val MOST = 4
        private const val USUAL = 2

        /** Голова рванулась — модель ищет её заново и думает дольше обычного. */
        private const val SPARE = 1
        private const val SEEN = 8
    }
}
