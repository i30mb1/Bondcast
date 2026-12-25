package n7.bondcast.alerts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import n7.bondcast.logging.Log
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.PanelLink
import n7.bondcast.memes.memeServer
import n7.bondcast.settings.CardPlace
import n7.bondcast.settings.StreamSettings
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * @param scope выполняет по одной задаче за раз и по порядку. @param save поменять настройки донатов; null — это не трогать.
 * @param device номер телефона для панели: на диске не живёт, после перезапуска приложения для неё это другой телефон.
 */
internal class DonationsPanelImpl(
    private val scope: CoroutineScope,
    private val desk: DonationDesk,
    private val settings: Flow<StreamSettings>,
    private val save: suspend (enabled: Boolean?, voice: Boolean?, volume: Float?, place: CardPlace?) -> Unit,
    private val talk: DonationsTalk,
    private val air: Flow<Boolean>,
    private val device: String = Random.nextBytes(16).toHexString(),
    private val time: TimeSource = TimeSource.Monotonic,
) : DonationsPanel {

    // не «да/нет»: новое окно приложения открывается раньше, чем закроется прежнее
    private val windows = MutableStateFlow(0)

    /** Какой снимок у панели. null — она ещё не отвечала: сначала спросим, прежней версии сервера снимок ни к чему. */
    private var known: String? = null
    private var isOpen = false

    /** Итоги последних команд. Панель повторяет команду, пока не узнает итог, а сыграть донат дважды нельзя. */
    private val done = LinkedHashMap<String, JsonObject>()
    private val unsent = MutableStateFlow<List<JsonObject>>(emptyList())

    override fun start() {
        if (!desk.state.value.isAvailable) return
        scope.launch {
            val told = combine(desk.state, settings, air) { state, settings, air -> DonationsTold(device, air, DonationsJson.snapshot(state, settings)) }.stateIn(scope)
            val server = combine(settings.map { it.memeServer() }.distinctUntilChanged(), windows.map { it > 0 }.distinctUntilChanged(), air) { server, screen, air -> server.takeIf { screen || air } }
            PanelLink(server, told, unsent, ::ask, heard = { _, results, reply -> heard(results, reply) }, ::settle, time).run()
        }
    }

    /** В эфире сеть нужна ему: на раздел не смотрят — с рассказом не спешим. Откроют — панель ответит сразу, и снимок уйдёт. */
    private fun settle(told: DonationsTold) = if (told.air && !isOpen) SETTLE_ON_AIR else SETTLE

    override fun onScreen(on: Boolean) {
        windows.update { if (on) it + 1 else it - 1 }
    }

    private suspend fun ask(server: MemeServer, told: DonationsTold, results: List<JsonObject>): DonationsReply.Ready? =
        talk.tell(server, told, withSnapshot = known != null && known != told.version, results) as? DonationsReply.Ready

    private suspend fun heard(results: List<JsonObject>, reply: DonationsReply.Ready) {
        known = reply.known.orEmpty()
        isOpen = reply.isOpen
        unsent.update { it - results.toSet() }
        reply.commands.forEach { command ->
            val id = command.string("id") ?: return@forEach
            val result = done.getOrPut(id) { DonationsJson.result(id, refusal = perform(command)) }
            if (done.size > KEEP) done.remove(done.keys.first())
            unsent.update { if (result in it) it else it + result }
        }
        // итог команды и то, что она поменяла, уйдут вместе
        delay(PanelLink.BREATH)
    }

    /** @return код отказа; null — сделано. */
    private suspend fun perform(command: JsonObject): String? {
        val kind = command.string("do")
        val donation = (command["donation"] as? JsonPrimitive)?.longOrNull
        val state = desk.state.value
        Log.i(TAG, "просьба панели: $kind")
        when (kind) {
            "replay" -> if (donation != null && state.recent.any { it.id == donation }) desk.replay(donation) else return "gone"
            // пока просьба шла, донат мог доиграть — следующий не трогаем
            "skip" -> if (state.playing?.id == donation) desk.skip()
            "set" -> return set(command)
            else -> return "bad"
        }
        return null
    }

    private suspend fun set(command: JsonObject): String? {
        fun flag(name: String) = (command[name] as? JsonPrimitive)?.booleanOrNull
        val volume = (command["volume"] as? JsonPrimitive)?.intOrNull
        val place = command["place"]?.let { DonationsJson.place(it) ?: return "bad" }
        return try {
            save(flag("enabled"), flag("voice"), volume?.let { it.coerceIn(0, 100) / 100f }, place)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "настройки донатов не записались", e)
            "failed"
        }
    }

    private fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val TAG = "Donations"
        const val KEEP = 50

        /** Донат пришёл и тут же заиграл — это один рассказ. */
        val SETTLE = 500.milliseconds
        val SETTLE_ON_AIR = 15.seconds
    }
}
