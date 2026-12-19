package n7.bondcast.home

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ищет сервер в одной сети: спрашивает все домашние адреса и внешний сразу, ждать их по очереди незачем.
 *
 * Внешний спрашиваем ради новостей: компьютер мог получить другой домашний адрес, и сервер сам его называет. Ответ
 * подписан, поэтому новому адресу верим — но и его проверяем, как любой другой.
 */
public class HomeSearch internal constructor(
    private val check: HomeCheck,
    private val onNews: (HomeServer, List<String>) -> Unit,
) {
    /** [host] — домашний адрес, по которому ответил наш сервер. [answered] — ответил хоть кто-то из наших. */
    public data class Result(val host: String?, val answered: Boolean)

    private class Learned(val password: String, val hosts: List<String>)

    private class Asked(val host: String, val atHome: Boolean, val answer: HomeAnswer)

    private val learned = MutableStateFlow<Learned?>(null)

    private fun known(server: HomeServer, learned: Learned?): List<String> =
        learned?.takeIf { it.password == server.password }?.hosts ?: server.hosts

    /**
     * @param atHome false — сотовая: домашних адресов там быть не может, только узнаём новости.
     * @param graceMs внешний адрес уже ответил, домашний ещё нет: сколько его ждать. Дома он отвечает раньше.
     */
    public suspend fun find(server: HomeServer, network: HomeNetwork, atHome: Boolean, timeoutMs: Long, graceMs: Long = timeoutMs): Result {
        var answered = false
        val host = withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val answers = Channel<Asked>(Channel.UNLIMITED)
                val asked = HashSet<String>()
                var waiting = 0

                fun ask(host: String, port: Int, atHome: Boolean) {
                    waiting++
                    launch { answers.send(Asked(host, atHome, check.ask(network, host, port, server.password))) }
                }

                fun askHome(hosts: List<String>) {
                    if (atHome) hosts.filter(asked::add).forEach { ask(it, server.homePort, atHome = true) }
                }

                askHome(known(server, learned.value))
                ask(server.outsideHost, server.outsidePort, atHome = false)
                var limit = timeoutMs
                var found: String? = null
                while (waiting > 0 && found == null) {
                    val got = withTimeoutOrNull(limit) { answers.receive() } ?: break
                    waiting--
                    val ours = got.answer as? HomeAnswer.Ours ?: continue
                    answered = true
                    if (got.atHome) found = got.host else limit = graceMs
                    learn(server, confirmed = found, ours.home)
                    askHome(ours.home)
                }
                coroutineContext.cancelChildren()
                found
            }
        }
        return Result(host, answered)
    }

    private fun learn(server: HomeServer, confirmed: String?, named: List<String>) {
        if (named.isEmpty()) return
        // по этому адресу только что ответили — даже если сам сервер о нём не знает, терять его нельзя
        val hosts = homeAddresses(listOfNotNull(confirmed) + named)
        if (hosts.toSet() == known(server, learned.value).toSet()) return
        learned.value = Learned(server.password, hosts)
        onNews(server, hosts)
    }

    /** Ждёт, пока сервер назовёт новые домашние адреса, но не дольше [timeoutMs]. */
    public suspend fun awaitNews(timeoutMs: Long) {
        val before = learned.value
        withTimeoutOrNull(timeoutMs) { learned.first { it !== before } }
    }
}

/** @param onNews сервер назвал другие домашние адреса; запомнить их — дело приложения. Зовут из любого потока. */
public fun homeSearch(onNews: (HomeServer, List<String>) -> Unit): HomeSearch =
    HomeSearch(HomeCheckWithLogging(HomeCheckImpl()), onNews)
