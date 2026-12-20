package n7.bondcast.stream

/**
 * Подменяет кадры обычного звука тонкими того же момента.
 *
 * Обычный кодер работает всегда и задаёт время и порядок кадров, второй даёт только содержимое. Поэтому переход в обе стороны
 * не даёт ни паузы, ни сдвига, а если второй кодер опоздал или сломался, уходит обычный кадр — звук не пропадает никогда.
 *
 * Пары ищутся по номеру куска звука с микрофона, а не по времени: кодеры Android считают время кадров сами, от своего начала,
 * и у двух кодеров одного и того же звука оно расходится на сотню миллисекунд.
 *
 * Тонкий кадр готов чуть позже обычного, и кадры ждут его в очереди — но не дольше [MAX_WAITING] следующих.
 *
 * @param F обычный кадр.
 */
internal class ThinSwap<F> {
    class Out<F>(val frame: F, /** Тонкое содержимое; null — кадр уходит как есть. */ val thin: ByteArray?)

    private class Waiting<F>(val number: Long, val frame: F)
    private class Thin(val number: Long, val data: ByteArray)

    private val waiting = ArrayDeque<Waiting<F>>()
    private val ready = ArrayDeque<Thin>()
    private var from = NEVER
    private var next = 0L

    /** С какого кадра тонкие годятся: первые — разгон кодера. null — тонкий звук выключен. */
    fun useFrom(number: Long?) {
        from = number ?: NEVER
        ready.clear()
    }

    fun onThin(number: Long, data: ByteArray) {
        if (number < from) return
        ready.addLast(Thin(number, data))
        // обычных кадров нет давно — эфир встал, копить незачем
        if (ready.size > MAX_READY) ready.removeFirst()
    }

    /** Следующий по порядку обычный кадр. Возвращает то, что пора отправить, тоже по порядку. */
    fun onFull(frame: F): List<Out<F>> {
        val number = next++
        if (waiting.isEmpty() && number < from) return listOf(Out(frame, null))
        waiting.addLast(Waiting(number, frame))
        val out = ArrayList<Out<F>>(1)
        while (waiting.isNotEmpty()) {
            val head = waiting.first()
            while (ready.isNotEmpty() && ready.first().number < head.number) ready.removeFirst()
            val thin = ready.firstOrNull()?.takeIf { it.number == head.number }
            // тонкий кодер уже ушёл дальше, или ждать больше нельзя, или тонкий звук уже выключен
            val hopeless = ready.isNotEmpty() || waiting.size > MAX_WAITING || head.number < from
            if (thin == null && !hopeless) break
            if (thin != null) ready.removeFirst()
            waiting.removeFirst()
            out.add(Out(head.frame, thin?.data))
        }
        return out
    }

    /** Начало или конец эфира: счёт с нуля. Отдаёт кадры, которые ещё ждали, чтобы их освободить. */
    fun reset(): List<F> {
        val left = waiting.map { it.frame }
        waiting.clear()
        useFrom(null)
        next = 0
        return left
    }

    private companion object {
        const val NEVER = Long.MAX_VALUE

        /** 140 мс: телефон под нагрузкой отдаёт звук пачками по нескольку кадров. */
        const val MAX_WAITING = 6
        const val MAX_READY = 50
    }
}
