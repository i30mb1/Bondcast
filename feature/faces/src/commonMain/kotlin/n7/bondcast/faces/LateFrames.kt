package n7.bondcast.faces

/**
 * Сколько кадров камеры потерялось из-за эффекта. Одного промежутка между кадрами мало: в темноте камера сама снимает реже. Поэтому кадр
 * опоздал, только если и промежуток вырос, и прошлый кадр к этому времени ещё не дорисовали.
 */
internal class LateFrames {

    private val gaps = LongArray(15)
    private var seen = 0
    private var lastNs = 0L

    /** Обычный промежуток. Остаётся от прошлого показа: второй начинается через пару кадров, мерить по ним нечего. */
    private var usualNs = 0L

    var count = 0
        private set

    /** Новый показ. */
    fun restart() {
        seen = 0
        lastNs = 0L
        count = 0
    }

    /** Кадр до эффекта. */
    fun before(timeNs: Long) {
        if (lastNs != 0L) gaps[seen++ % gaps.size] = timeNs - lastNs
        lastNs = timeNs
        if (seen < ENOUGH) return
        val known = minOf(seen, gaps.size)
        // медиана: пока собираются шейдеры, отдельные кадры опаздывают
        usualNs = gaps.copyOf(known).apply { sort() }[known / 2]
    }

    /** Кадр с эффектом. @param isBehind видеочип ещё рисует прошлый. @param tookNs сколько прошлый занял у процессора. */
    fun during(timeNs: Long, isBehind: Boolean, tookNs: Long) {
        val gap = timeNs - lastNs
        lastNs = timeNs
        if (usualNs != 0L && gap > usualNs * 3 / 2 && (isBehind || tookNs > usualNs)) count++
    }

    companion object {
        private const val ENOUGH = 5

        /** Столько за показ — и следующий пойдёт попроще. */
        const val SLOW = 8

        /** Не успевает и простой: эфир дороже, показ кончаем. */
        const val HOPELESS = 20
    }
}
