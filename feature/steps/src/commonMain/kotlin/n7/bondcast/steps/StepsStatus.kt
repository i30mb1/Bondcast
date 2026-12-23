package n7.bondcast.steps

/** Что сейчас с шагомером. Узнаётся только после [StepsCounter.start]: до запуска система может обещать датчик, которого нет. */
public enum class StepsStatus {
    /** Ещё не ответил. */
    CHECKING,

    /** Считает: числу можно верить, в том числе нулю. */
    READY,

    /** Датчика нет. iPad узнаёт об этом лишь из ошибки запроса: на вопрос «умеешь ли считать» он отвечает «да». */
    NO_SENSOR,

    /** Человек закрыл доступ к шагам. */
    NO_ACCESS,

    ;

    /** Рамка идёт в кадр, только когда в ней есть что показать: пустая или с вечным нулём зрителю не нужна. */
    public fun onAir(wanted: Boolean): Boolean = wanted && this == READY

    /** Переключатель стоит включённым и пока шагомер отвечает, иначе он дёргался бы туда-обратно. */
    public fun switchedOn(wanted: Boolean): Boolean = wanted && (this == READY || this == CHECKING)
}
