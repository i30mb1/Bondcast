package n7.bondcast.home

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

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
    /**
     * @param host домашний адрес, по которому ответил наш сервер. @param answered ответил хоть кто-то из наших.
     * @param wrongPassword сервер есть, но пароль у него уже другой.
     */
    public data class Result(val host: String?, val answered: Boolean, val wrongPassword: Boolean = false)

    /** [from] — что стояло в настройках, когда сервер назвал [hosts]. */
    private class Learned(val password: String, val from: List<String>, val hosts: List<String>)

    private class Asked(val host: String, val atHome: Boolean, val answer: HomeAnswer)

    private val learned = MutableStateFlow<Learned?>(null)

    /** Чему научились у этого сервера. Не важнее настроек: человек мог отсканировать код заново, потому что там устарело. */
    private fun learnedFrom(server: HomeServer): Learned? = learned.value?.takeIf { it.password == server.password }

    /**
     * Что сейчас должно стоять в настройках: либо последняя новость, либо то, что человек поменял после неё. Идущий эфир
     * держит настройки, с которыми начался, поэтому [Learned.from] — тоже «до новости», а не правка.
     */
    private fun saved(server: HomeServer): List<String> =
        learnedFrom(server)?.takeIf { server.hosts == it.from || server.hosts == it.hosts }?.hosts ?: server.hosts

    /**
     * @param atHome false — сотовая: домашних адресов там быть не может, только узнаём новости.
     * @param graceMs внешний адрес уже ответил, домашний ещё нет: сколько его ждать. Дома он отвечает раньше.
     */
    public suspend fun find(server: HomeServer, network: HomeNetwork, atHome: Boolean, timeoutMs: Long, graceMs: Long = timeoutMs): Result {
        var answered = false
        var wrongPassword = false
        val named = LinkedHashSet<String>()
        val asked = HashSet<String>()
        val confirmed = LinkedHashSet<String>()
        val host = withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val answers = Channel<Asked>(Channel.UNLIMITED)
                var waiting = 0

                fun ask(host: String, port: Int, atHome: Boolean) {
                    waiting++
                    launch { answers.send(Asked(host, atHome, check.ask(network, host, port, server.password))) }
                }

                fun askHome(hosts: List<String>) {
                    if (atHome) hosts.filter(asked::add).forEach { ask(it, server.homePort, atHome = true) }
                }

                askHome(server.hosts + learnedFrom(server)?.hosts.orEmpty())
                ask(server.outsideHost, server.outsidePort, atHome = false)
                var limit = timeoutMs
                val silent = asked.toMutableSet()
                // Адрес нашёлся — всё, кроме одного случая: новость вычеркнула бы адрес из настроек, который ещё не успел
                // ответить. Так бывает раз на смену адреса, и ждём недолго
                fun endangered() = named.isNotEmpty() && saved(server).any { it in silent && it !in named }
                while (waiting > 0 && (confirmed.isEmpty() || endangered())) {
                    val got = withTimeoutOrNull(limit) { answers.receive() } ?: break
                    waiting--
                    if (got.atHome) silent -= got.host
                    if (got.answer == HomeAnswer.WrongPassword) wrongPassword = true
                    val ours = got.answer as? HomeAnswer.Ours ?: continue
                    answered = true
                    if (got.atHome) confirmed += got.host
                    limit = if (confirmed.isEmpty()) graceMs else min(graceMs, LAST_WORD_MS)
                    named += ours.home
                    askHome(ours.home)
                }
                coroutineContext.cancelChildren()
                confirmed.firstOrNull()
            }
        } ?: confirmed.firstOrNull()
        learn(server, confirmed, named, asked)
        return Result(host, answered, wrongPassword)
    }

    /** Новости — в конце поиска: раньше неизвестно, отвечает ли адрес из настроек, а отвечающий стирать нельзя. */
    private fun learn(server: HomeServer, confirmed: Set<String>, named: Set<String>, asked: Set<String>) {
        if (named.isEmpty()) return
        val before = saved(server)
        // По confirmed только что ответили — даже если сам сервер о нём не знает, терять его нельзя. Не спрошенные (новость
        // пришла по сотовой) тоже остаются: их мог только что вписать человек, а вычеркнет их проверка дома. Дома мы — только
        // если ответил хоть один домашний: в чужом Wi-Fi молчат все, и это ничего о них не говорит
        val hosts = homeAddresses(confirmed.toList() + named + before.filter { it !in asked || confirmed.isEmpty() })
        if (hosts.toSet() == before.toSet()) return
        learned.value = Learned(server.password, from = server.hosts, hosts)
        onNews(server.copy(hosts = before), hosts)
    }

    /** Ждёт, пока сервер назовёт новые домашние адреса, но не дольше [timeoutMs]. */
    public suspend fun awaitNews(timeoutMs: Long) {
        val before = learned.value
        withTimeoutOrNull(timeoutMs) { learned.first { it !== before } }
    }

    private companion object {
        const val LAST_WORD_MS = 200L
    }
}

/**
 * @param onNews сервер назвал другие домашние адреса; запомнить их — дело приложения. В [HomeServer.hosts] — какие были до
 * этого: стоят уже не они — значит, человек только что вписал свои, и его правка важнее. Зовут из любого потока.
 */
public fun homeSearch(onNews: (HomeServer, List<String>) -> Unit): HomeSearch =
    HomeSearch(HomeCheckWithLogging(HomeCheckImpl()), onNews)
