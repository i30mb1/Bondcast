package n7.bondcast.obs

import n7.bondcast.logging.Log
import n7.bondcast.settings.TelemetryAddress

/** Пишет команды и перемены: опрос идёт каждые две секунды, и одинаковые ответы только засоряли бы журнал. */
internal class ObsServerWithLogging(private val origin: ObsServer) : ObsServer {

    private var last: String? = null

    override suspend fun ask(address: TelemetryAddress, password: String, command: ObsCommand, ticket: String): ObsReply {
        if (command != ObsCommand.Look) Log.i(TAG, "просим: $command")
        return origin.ask(address, password, command, ticket).also { reply ->
            val said = when (reply) {
                is ObsReply.Seen -> reply.data.optString("state")
                ObsReply.WrongPassword -> "другой пароль"
                ObsReply.OldServer -> "про пульт не знает"
                is ObsReply.Silent -> "не ответил: ${reply.cause}"
            }
            if (said != last) Log.i(TAG, "сервер: $said")
            last = said
        }
    }

    private companion object {
        const val TAG = "ObsControl"
    }
}
