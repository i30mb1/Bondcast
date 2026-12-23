package n7.bondcast.camerax

/**
 * Каким боком телефон держат на самом деле, по датчику положения.
 *
 * Экрану верить можно не всегда: 22.12.2026 его погасили и зажгли в эфире, приложение оказалось поверх блокировки, Android
 * поставил экран обычным боком и две минуты не поворачивал — полминуты зритель видел двор вверх ногами. Датчик ошибается
 * иначе: при взмахе покажет другой бок на миг. Поэтому верим ему, только когда он держится [STEADY_MS].
 */
internal class HeldSide {
    private var seen: Int? = null
    private var seenAtMs = 0L

    /** Бок, в котором датчик уверен. null — телефон ещё не держали горизонтально. */
    var steady: Int? = null
        private set

    /**
     * Датчик показал [side]: горизонтальный бок, а null — вертикально, плашмя или наискосок. Возвращает true, если бок новый и
     * через [STEADY_MS] надо позвать [settle]: неподвижный телефон датчик второй раз не покажет.
     */
    fun see(side: Int?, nowMs: Long): Boolean {
        if (side == seen) return false
        seen = side
        seenAtMs = nowMs
        return side != null && side != steady
    }

    fun settle(nowMs: Long) {
        if (seen != null && nowMs - seenAtMs >= STEADY_MS) steady = seen
    }

    /**
     * Каким боком снимать, если экран стоит как [display]; null — он погашен или вертикальный, оставить прежний.
     *
     * Экран повернулся туда же, куда показывает датчик, — ждать уверенности незачем. И запомнить этот бок надо сразу: 23.12.2026
     * телефон чуть наклоняли, датчик замолкал раньше, чем набиралась секунда, и кадр прыгал на прежний бок, вверх ногами.
     */
    fun with(display: Int?): Int? {
        if (display != null && display == seen) steady = display
        return steady ?: display
    }

    fun reset() {
        seen = null
        steady = null
    }

    companion object {
        const val STEADY_MS = 1_000L
    }
}
