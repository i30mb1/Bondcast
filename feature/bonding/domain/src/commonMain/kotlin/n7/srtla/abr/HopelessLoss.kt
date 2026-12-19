package n7.srtla.abr

/**
 * Потери на пути, где повтор уже не успевает: каждая — битая картинка до следующего ключевого кадра, и чем меньше
 * пакетов, тем реже. Поэтому после такой потери битрейт чуть снижаем и какое-то время не поднимаем.
 *
 * Сообщение о потере может прийти, когда телефон пакет уже выбросил, и в счётчик потерь она не попадёт. Тогда её выдаёт
 * выброс без перерыва: подтверждения ждут дыру. Одиночный выброс — это длинный ключевой кадр, он до сервера дошёл.
 */
internal class HopelessLoss {
    private var dropSinceNanos = 0L
    private var seenNanos = 0L

    /** Звать на каждый замер. true — потеряли прямо сейчас. */
    fun update(lost: Boolean, dropped: Boolean, nowNanos: Long): Boolean {
        if (!dropped) dropSinceNanos = 0L else if (dropSinceNanos == 0L) dropSinceNanos = nowNanos
        val now = lost || dropSinceNanos != 0L && nowNanos - dropSinceNanos >= DROP_IS_LOSS_NANOS
        if (now) seenNanos = nowNanos
        return now
    }

    fun recent(nowNanos: Long): Boolean = seenNanos != 0L && nowNanos - seenNanos < MEMORY_NANOS

    fun reset() {
        dropSinceNanos = 0L
        seenNanos = 0L
    }

    private companion object {
        const val DROP_IS_LOSS_NANOS = 600_000_000L
        const val MEMORY_NANOS = 10_000_000_000L
    }
}
