package n7.bondcast.steps

import kotlinx.coroutines.flow.StateFlow

/** Аппаратный шагомер телефона. */
public interface StepsCounter {

    /** Сырое число с датчика: копится с последней перезагрузки телефона. */
    public val rawSteps: StateFlow<Int>

    /** Обещает ли система шагомер вообще. Окончательный ответ — в [status]. */
    public val available: Boolean

    public val status: StateFlow<StepsStatus>

    /** Повторный вызов безвреден: если в прошлый раз не пустили, пробует снова. */
    public fun start()

    public fun stop()
}
