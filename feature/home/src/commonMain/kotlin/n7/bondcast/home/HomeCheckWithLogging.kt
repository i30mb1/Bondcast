package n7.bondcast.home

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import n7.bondcast.logging.Log

/** Пишет в журнал только перемены: на улице домашний адрес молчит часами. */
internal class HomeCheckWithLogging(private val origin: HomeCheck) : HomeCheck {

    private val last = HashMap<String, HomeAnswer>()
    private val lock = Mutex()

    override suspend fun ask(network: HomeNetwork, host: String, port: Int, password: String): HomeAnswer =
        origin.ask(network, host, port, password).also { answer ->
            val key = "${network.key} $host:$port"
            val changed = lock.withLock {
                // сетей за день бывает много, помнить их все незачем
                if (last.size >= MAX_REMEMBERED) last.clear()
                last.put(key, answer) != answer
            }
            if (changed) {
                val who = when (answer) {
                    is HomeAnswer.Ours -> "наш сервер, домашние адреса ${answer.home}"
                    HomeAnswer.WrongPassword -> "наш сервер, но с другим паролем"
                    HomeAnswer.Stranger -> "чужое устройство"
                    HomeAnswer.Silent -> "молчит"
                }
                Log.i("Home", "$host:$port через ${network.key}: $who")
            }
        }

    private companion object {
        const val MAX_REMEMBERED = 100
    }
}
