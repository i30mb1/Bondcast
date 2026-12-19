package n7.bondcast.telemetry

import n7.bondcast.logging.Log
import n7.bondcast.settings.TelemetryCheck

/** Пишет в журнал только перемены: отправка идёт каждые несколько секунд, и лог утонул бы в ней. */
internal class TelemetryApiWithLogging(private val origin: TelemetryApi) : TelemetryApi {

    private var last = ""

    override suspend fun send(
        server: TelemetryServer,
        session: String,
        offset: Long,
        body: ByteArray,
        timeoutMs: Long,
    ): SendResult = origin.send(server, session, offset, body, timeoutMs).also { result ->
        val kind = when (result) {
            is SendResult.Received -> if (result.matched) "принято" else "место не совпало"
            SendResult.WrongPassword -> "пароль не подошёл"
            SendResult.Refused -> "кусок отвергнут"
            SendResult.Failed -> "не дошло"
        }
        if (kind != last) Log.i(TAG, "отправка: $kind (${body.size} Б с $offset)")
        last = kind
    }

    override suspend fun ping(server: TelemetryServer): TelemetryCheck =
        origin.ping(server).also { Log.i(TAG, "проверка: $it") }

    private companion object {
        const val TAG = "Telemetry"
    }
}
