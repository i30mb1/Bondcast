package n7.bondcast.stream

/**
 * Не даёт второму кодеру звука безнадёжно отстать и помнит, какому куску звука принадлежит каждый его кадр.
 *
 * На занятом телефоне куски копятся быстрее, чем кодер их разбирает, а опоздавший тонкий кадр никому не нужен: вместо него уже
 * ушёл обычный. Поэтому отставший кодер бросает накопленное и продолжает со свежего.
 */
internal class ThinPace {
    private val numbers = ArrayDeque<Long>()
    private var skipping = false
    private var warmUp = WARM_UP_FRAMES

    /** Отдавать ли кодеру кусок [number], если самый свежий сейчас [newest]. */
    fun take(number: Long, newest: Long): Boolean {
        val lag = newest - number
        skipping = if (skipping) lag > 0 else lag > MAX_LAG
        if (skipping) {
            warmUp = WARM_UP_FRAMES
            return false
        }
        numbers.addLast(if (warmUp > 0) WARMING else number)
        if (warmUp > 0) warmUp--
        return true
    }

    /** Кодер отдал кадр: сколько кусков вошло, столько кадров и выйдет, в том же порядке. null — кадр не годится. */
    fun onFrame(): Long? = numbers.removeFirstOrNull()?.takeIf { it != WARMING }

    companion object {
        private const val WARMING = -1L

        /** Меньше, чем обычные кадры ждут тонкий в [ThinSwap]: позже он всё равно не пригодится. */
        private const val MAX_LAG = 4L

        /** Первые кадры с начала или после пропуска звучат хуже: кодер не знает, что было до них. */
        const val WARM_UP_FRAMES = 3
    }
}
