package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.donations.DonationAlerts
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState
import n7.bondcast.memes.StageLine
import n7.bondcast.settings.StreamSettings
import kotlin.time.Duration.Companion.seconds

/**
 * Сводит DonationAlerts, список на диске, настройки и очередь. Всё состояние живёт в одном потоке [scope], поэтому замков нет.
 *
 * @param scope тот же, на котором работает [line]. @param alerts null — донатов в этой сборке ещё нет.
 */
internal class DonationDeskImpl(
    private val scope: CoroutineScope,
    private val line: StageLine,
    private val alerts: DonationAlerts?,
    private val settings: Flow<StreamSettings>,
    private val files: DonationFiles,
    private val list: DonationList,
    queue: (settings: StateFlow<StreamSettings>) -> DonationQueue,
) : DonationDesk {

    private val current = MutableStateFlow(DonationDeskState(isAvailable = alerts != null))
    override val state: StateFlow<DonationDeskState> = current.asStateFlow()

    private val known = MutableStateFlow(StreamSettings())
    private val queue = queue(known)

    // не «да/нет»: новое окно приложения открывается раньше, чем закроется прежнее
    private var windows = 0

    private val loading = scope.launch(start = CoroutineStart.LAZY) {
        list.load(files.load())
        settings.first().let(::changed)
    }

    override fun start() {
        if (alerts == null) return
        loading.start()
        // UNDISPATCHED: подписаться раньше, чем донаты начнут приходить
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            alerts.donations.collect { donation ->
                loading.join()
                // пропущенные приходят разом: вне эфира они остаются в списке
                list.add(donation, queue::isBusy)?.let { queue.add(it.clean, windows > 0 && !donation.isLate) }
            }
        }
        scope.launch {
            loading.join()
            launch { settings.collect(::changed) }
            launch { list.version.collect { save() } }
            combine(list.version, queue.state, alerts.state) { _, queue, login -> stateOf(queue, login) }.collect { current.value = it }
        }
        alerts.start()
    }

    override fun onScreen(on: Boolean) = act { if (on) windows++ else windows-- }

    override fun replay(id: Long) = act { list[id]?.let { queue.replay(it.clean) } }

    override fun skip() = act { queue.skip() }

    override fun stop() = act { line.stop() }

    override suspend fun login(open: (url: String) -> Unit): DonationsLogin = alerts?.login(open) ?: DonationsLogin.FAILED

    override fun logout() {
        alerts?.logout()
    }

    /**
     * Пишет, пока не получится. DonationAlerts этот донат уже не пришлёт: свой номер он запомнил раньше. Новые за это время
     * попадут в следующую попытку.
     */
    private suspend fun save() {
        var pause = FIRST_PAUSE
        while (!files.save(list.saved())) {
            delay(pause)
            pause = minOf(pause * 2, MAX_PAUSE)
        }
    }

    private fun changed(settings: StreamSettings) {
        known.value = settings
        queue.switch(settings.donationsEnabled)
    }

    private fun stateOf(queue: DonationQueueState, login: DonationsState): DonationDeskState {
        val waiting = queue.waiting.toSet()
        val recent = list.recent().map { kept ->
            val status = when (kept.saved.id) {
                queue.playing -> DonationStatus.PLAYING
                in waiting -> DonationStatus.WAITING
                else -> when (kept.saved.mark) {
                    DonationMark.NOT_SHOWN -> DonationStatus.NOT_SHOWN
                    DonationMark.HEARD -> DonationStatus.HEARD
                    DonationMark.SHOWN -> DonationStatus.SHOWN
                }
            }
            kept.clean.run { DonationItem(id, name, amount, text, isVoice, kept.saved.at, status) }
        }
        return DonationDeskState(isAvailable = true, login, recent.firstOrNull { it.status == DonationStatus.PLAYING }, waiting.size, recent)
    }

    private fun act(block: () -> Unit) {
        scope.launch { block() }
    }

    private companion object {
        val FIRST_PAUSE = 1.seconds
        val MAX_PAUSE = 30.seconds
    }
}
