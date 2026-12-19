package n7.bondcast.telemetry

import n7.bondcast.home.HomeServer
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck

/** @param home тот же сервер в домашней сети, см. [TelemetryApiWithHomeAddress]. */
internal data class TelemetryServer(val address: TelemetryAddress, val password: String, val home: HomeServer? = null)

internal sealed interface SendResult {
    /** [size] — сколько байт файла есть на сервере. [matched] — наш кусок подошёл. */
    data class Received(val size: Long, val matched: Boolean) : SendResult
    data object WrongPassword : SendResult

    /** Этот кусок сервер не примет, сколько ни повторяй. */
    data object Refused : SendResult

    /** Не дошло или сервер занят: повторить позже. */
    data object Failed : SendResult
}

/** Приём данных на сервере: docs/telemetry.md, раздел «Приём». Не бросает, кроме отмены. */
internal interface TelemetryApi {
    suspend fun send(server: TelemetryServer, session: String, offset: Long, body: ByteArray, timeoutMs: Long): SendResult
    suspend fun ping(server: TelemetryServer): TelemetryCheck
}
