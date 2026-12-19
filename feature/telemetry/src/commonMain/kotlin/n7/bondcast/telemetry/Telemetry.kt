package n7.bondcast.telemetry

import n7.bondcast.settings.TelemetryControl
import n7.bondcast.stream.StreamObserver

/**
 * Данные об эфире: слушает контроллер, пишет файл и отправляет его на сервер стримера.
 *
 * Выключено в настройках — ничего не пишет и не отправляет. Эфиру не мешает: работает в своих
 * корутинах, все ошибки остаются внутри. Создаётся платформенной фабрикой `telemetry(...)`.
 */
public interface Telemetry :
    StreamObserver,
    TelemetryControl

/** Что за приложение и телефон — для первой строки файла. */
internal data class AppInfo(
    val version: String,
    val code: Int,
    val debug: Boolean,
    val os: String,
    val osVersion: String,
    val model: String,
)
