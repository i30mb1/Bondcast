package n7.bondcast.rewards

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.chat.twitch.TwitchRewardOrder
import n7.bondcast.chat.twitch.TwitchRewards
import n7.bondcast.memes.AirState
import n7.bondcast.memes.LibraryState
import n7.bondcast.memes.MemeController
import n7.bondcast.memes.PanelLink
import n7.bondcast.memes.RewardOrder
import n7.bondcast.memes.memeServer
import n7.bondcast.settings.StreamSettings
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Сводит заказы Twitch, мемы и панель. Всё состояние живёт в одном потоке [scope], поэтому замков на нём нет. Заказ уходит мемам
 * сразу: диск и сеть работают уже после.
 *
 * @param scope с SupervisorJob и диспетчером, который выполняет по одной задаче за раз и по порядку.
 */
internal class RewardDeskImpl(
    private val scope: CoroutineScope,
    private val twitch: TwitchRewards,
    private val memes: MemeController,
    private val settings: Flow<StreamSettings>,
    private val files: DeskFiles,
    private val talk: PanelTalk,
    private val io: CoroutineDispatcher,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val time: TimeSource = TimeSource.Monotonic,
) : RewardDesk {

    private val journal = OrderJournal(now)
    private val payback = Payback(journal, files, twitch, memes, now, ::play)
    private val commands = PanelCommands(scope, files, twitch, payback)

    private val current = MutableStateFlow(RewardsState())
    override val state: StateFlow<RewardsState> = current.asStateFlow()

    // не «да/нет»: новое окно приложения открывается раньше, чем закроется прежнее
    private val windows = MutableStateFlow(0)
    private val isOnAir = MutableStateFlow(false)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var memesOn = false

    /** О какой библиотеке мемов панель сказала последней. */
    private var library: String? = null

    /** Пора спросить у Twitch о заказах, пришедших без нас. */
    private var mayHaveMissed = true

    private val loading = scope.launch {
        journal.load(files.loadJournal())
        commands.start()
    }

    override fun start() {
        // UNDISPATCHED: подписаться раньше, чем заказы начнут приходить
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            memes.outcomes.collect {
                loading.join()
                journal.told(it)
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            twitch.orders.collect {
                loading.join()
                take(it)
            }
        }
        scope.launch {
            loading.join()
            follow()
            launch { work() }
            link().run()
        }
    }

    override fun air(state: AirState, unseenMs: Long) = act {
        isOnAir.value = state != AirState.OFF
        journal.air(state != AirState.OFF)
        memes.air(state, unseenMs)
    }

    override fun onScreen(on: Boolean) {
        windows.update { if (on) it + 1 else it - 1 }
    }

    override fun refund(orderId: String) = act { payback.refund(listOf(orderId)) }

    private fun follow() {
        scope.launch {
            combine(journal.version, twitch.channel) { _, channel -> stateOf(channel?.id, channel?.login) }.collect { current.value = it }
        }
        scope.launch { journal.version.collect { files.save(journal) } }
        scope.launch { journal.version.collect { wake() } }
        scope.launch { twitch.access.collect { wake() } }
        scope.launch {
            twitch.rewards.collect { all ->
                if (all != null) journal.known(all.associate { it.id to it.managed })
                wake()
            }
        }
        scope.launch {
            twitch.connections.collect {
                mayHaveMissed = true
                wake()
            }
        }
        scope.launch {
            settings.collect {
                memesOn = it.memesEnabled
                wake()
            }
        }
    }

    private fun stateOf(channelId: String?, login: String?) = RewardsState(
        recent = if (channelId == null) emptyList() else journal.last(RECENT, channelId, onlyMemes = true).map {
            RecentMeme(it.id, it.title, it.user, it.state, isOurs = it.managed == true, canRefund = it.canRefund, isAuto = it.auto)
        },
        queueUrl = login?.let { "https://www.twitch.tv/popout/moderator/$it/reward-queue" },
    )

    private suspend fun link(): PanelLink<Told, PanelReply.Ready> {
        val device = journal.saved().device
        val place = settings.map { it.memesPlace }.distinctUntilChanged()
        // журнал и место вместе: больше пяти потоков combine по отдельности не берёт
        val own = combine(journal.version, place) { _, place -> place }
        val told = combine(own, isOnAir, twitch.access, twitch.channel, twitch.rewards) { place, air, access, channel, rewards ->
            Told(device, air, access, channel, rewards, journal.last(TOLD, channel?.id), place)
        }.stateIn(scope)
        val server = combine(settings.map { it.memeServer() }, windows.map { it > 0 }.distinctUntilChanged(), isOnAir) { server, screen, air -> server.takeIf { screen || air } }
        return PanelLink(
            server = server,
            told = told,
            results = commands.results,
            ask = { to, story, results -> withContext(io) { talk.tell(to, story, results) } as? PanelReply.Ready },
            heard = { story, results, reply ->
                commands.delivered(results)
                commands.accept(reply.commands)
                heard(story, reply)
                // команду панель повторяет, пока нет результата: спрашивать, пока она выполняется, незачем
                if (commands.isBusy) withTimeoutOrNull(BUSY) { commands.results.first { it.isNotEmpty() } } else delay(PanelLink.BREATH)
            },
            // во время эфира сеть нужна ему
            settle = { if (it.air) SETTLE_ON_AIR else SETTLE },
            time = time,
        )
    }

    private fun heard(told: Told, reply: PanelReply.Ready) {
        journal.bind(reply.bound)
        reply.speak?.let(memes::speak)
        if (reply.library != null && reply.library != library) {
            // первую приложение забирает само, когда его открывают. Не вышло — например, iPhone ещё спрашивал про домашнюю
            // сеть — значит пора теперь: панель ответила
            if (library != null || memes.state.value.library is LibraryState.Failed) memes.refresh()
            library = reply.library
        }
        // без канала панель не знает, про чьи заказы речь, и о сыгранных молчит
        if (told.channel != null && told.channel == twitch.channel.value) journal.heard(reply.played)
        wake()
    }

    private fun take(order: TwitchRewardOrder) {
        val channel = twitch.channel.value ?: return
        play(
            Order(
                id = order.id,
                channel = channel.id,
                rewardId = order.rewardId,
                title = order.rewardTitle,
                user = order.userName,
                cost = order.cost,
                at = order.redeemedAtMs,
                seenAt = order.receivedAtMs,
                managed = twitch.rewards.value?.let { all -> all.managed(order.rewardId) },
                // файл мема на телефоне бывает и тогда, когда панель о привязке ещё не говорила
                isMeme = order.rewardId in journal.bound.orEmpty() || memes.state.value.items.any { it.rewardId == order.rewardId },
            ),
            order.text,
            order.sentAtMs,
            order.receivedAtMs,
        )
    }

    /** Награды в списке нет — он отстал от Twitch, и чья она, неизвестно. */
    private fun List<TwitchReward>.managed(rewardId: String): Boolean? = firstOrNull { it.id == rewardId }?.managed

    private fun play(order: Order, text: String) = play(order, text, now(), now())

    /** @param text в журнал не идёт: на диске слов зрителя быть не должно. */
    private fun play(order: Order, text: String, sentAtMs: Long, receivedAtMs: Long) {
        if (!journal.take(order)) return
        memes.order(RewardOrder(order.id, order.rewardId, order.title, order.user, order.at, sentAtMs, receivedAtMs, text))
    }

    /** Дела на Twitch, которые никто не ждёт: пропущенные заказы, возврат, закрытие после эфира. */
    private suspend fun work() {
        var failures = 0
        while (true) {
            if (settle()) {
                failures = 0
                pause()
            } else {
                delay(min(MAX_PAUSE_MS, FIRST_PAUSE_MS shl min(failures++, SHIFT_CAP)))
            }
        }
    }

    private suspend fun pause() {
        val next = twitch.channel.value?.let { journal.closeIn(it.id) }?.milliseconds ?: Duration.INFINITE
        withTimeoutOrNull(next) { wake.receive() }
    }

    /** false — сбой, повторить позже. */
    private suspend fun settle(): Boolean {
        if (twitch.access.value != TwitchAccess.READY) return true
        var isFine = true
        if (mayHaveMissed && memesOn && journal.bound != null && twitch.rewards.value != null) {
            mayHaveMissed = false
            if (!payback.findMissed()) {
                mayHaveMissed = true
                isFine = false
            }
        }
        isFine = payback.refundDue(memesOn) && isFine
        return payback.closeDue() && isFine
    }

    private fun wake() {
        wake.trySend(Unit)
    }

    private fun act(block: suspend () -> Unit) {
        scope.launch {
            loading.join()
            block()
        }
    }

    private companion object {
        const val RECENT = 30

        /** Больше панель за раз не примет. */
        const val TOLD = 100
        val BUSY = 2.seconds
        val SETTLE = 1.seconds
        val SETTLE_ON_AIR = 5.seconds
        const val FIRST_PAUSE_MS = 2_000L
        const val MAX_PAUSE_MS = 60_000L
        const val SHIFT_CAP = 5
    }
}
