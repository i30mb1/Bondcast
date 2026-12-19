package n7.bondcast.settings

import kotlinx.coroutines.flow.StateFlow

/** Что экрану настроек нужно от отправки данных об эфире. */
public interface TelemetryControl {

    public val status: StateFlow<TelemetryStatus>

    /** Пробный запрос с этими настройками, ещё не сохранёнными. */
    public suspend fun check(settings: StreamSettings): TelemetryCheck
}

public data class TelemetryStatus(
    /** Записано, но до сервера ещё не дошло. */
    val pendingBytes: Long = 0,
    /** С запуска приложения что-то дошло. */
    val delivered: Boolean = false,
    /** Сервер не принял пароль: отправка стоит, пока его не поменяют. */
    val wrongPassword: Boolean = false,
)

public enum class TelemetryCheck {
    OK,
    WRONG_PASSWORD,
    NO_ANSWER,

    /** Адрес домашний, а в домашнюю сеть приложение не пустили. */
    NO_LOCAL_ACCESS,

    /** Ответил, но не так, как приёмник данных: там что-то другое или старый сервер. */
    UNEXPECTED,
}
