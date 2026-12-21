package n7.bondcast.stream

/**
 * Чей кадр сейчас идёт в эфир, когда размер картинки меняется на ходу.
 *
 * Пока новый кодер не выдал первый (ключевой) кадр, в эфир идут последние кадры старого: начать с промежуточного зрителю
 * нечем, у него нет ни картинки, на которую тот ссылается, ни описания нового размера. С ключевого кадра нового старый
 * замолкает — его запоздавшие кадры выбрасываются, иначе декодер получил бы кусок старого потока посреди нового.
 *
 * Кодер [MAIN] — штатный кодер StreamPack, остальные номера — свои, см. [SideVideoEncoder].
 */
internal class ResizeSwitch {
    /** Чьи кадры идут в эфир. */
    var current: Int = MAIN
        private set

    /** Кого ждём: его первый ключевой кадр и станет стыком. null — смены нет. */
    var next: Int? = null
        private set

    /** Ждать кадров [encoder]. Ждали другого — тот больше не нужен, его номер возвращается. */
    @Synchronized
    fun begin(encoder: Int): Int? {
        val dropped = next?.takeIf { it != encoder }
        next = encoder.takeIf { it != current }
        return dropped
    }

    /** Смена не случилась (кодер не дал ключевого кадра): остаётся прежний. @return номер брошенного кодера. */
    @Synchronized
    fun cancel(): Int? = next.also { next = null }

    /**
     * Ждать [encoder] больше не будем. Под тем же замком, что [onFrame]: его ключевой кадр, пришедший в тот же миг, либо уже
     * сменил кодер, либо после этого будет выброшен — середины, где в эфире он, а рисуют в прежний, нет.
     * @return true — опоздали отказаться: [encoder] уже в эфире, смена вышла
     */
    @Synchronized
    fun giveUp(encoder: Int): Boolean {
        if (current == encoder) return true
        if (next == encoder) next = null
        return false
    }

    /** Эфир кончился: следующий начнётся со штатного кодера. */
    @Synchronized
    fun reset() {
        current = MAIN
        next = null
    }

    /** Что делать с кадром кодера [encoder]. */
    @Synchronized
    fun onFrame(encoder: Int, keyFrame: Boolean): Handover = when {
        encoder == next && keyFrame -> {
            val old = current
            current = encoder
            next = null
            Handover.Switched(old)
        }
        encoder == current -> Handover.Pass
        else -> Handover.Drop
    }

    companion object {
        const val MAIN = 0
    }
}

internal sealed interface Handover {
    data object Pass : Handover

    data object Drop : Handover

    /** Кадр идёт в эфир и с него начинается новый кодер; [retired] больше не нужен. */
    data class Switched(val retired: Int) : Handover
}
