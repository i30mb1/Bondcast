package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import n7.bondcast.settings.StreamSettings

/**
 * Сводит библиотеку, очередь и настройки. Всё состояние живёт в одном потоке [scope], поэтому замков нет.
 *
 * @param scope с SupervisorJob и диспетчером, который выполняет по одной задаче за раз и по порядку.
 * @param messages кто показывает и читает то, что зритель написал к заказу.
 */
internal class MemeControllerImpl(
    private val scope: CoroutineScope,
    private val settings: Flow<StreamSettings>,
    private val library: (rewards: () -> List<RewardInfo>?) -> MemeLibrary,
    private val queue: (volume: () -> Float, tell: (RewardOrder, MemeFate) -> Unit) -> MemeQueue,
    private val player: MemePlayer,
    private val messages: ViewerMessages,
) : MemeController {

    private val current = MutableStateFlow(MemesState())
    override val state: StateFlow<MemesState> = current.asStateFlow()

    // без предела: потерянная судьба — это баллы, которые никто не вернёт
    private val fates = MutableSharedFlow<MemeOutcome>(extraBufferCapacity = Int.MAX_VALUE)
    override val outcomes: SharedFlow<MemeOutcome> = fates.asSharedFlow()

    private var known = StreamSettings()
    private var rewards: List<RewardInfo>? = null
    private var air = AirState.OFF
    private val memes = library { rewards }
    private val line = queue({ known.memesVolume }, ::tell)

    init {
        scope.launch {
            known = settings.first()
            settings.collect(::changed)
        }
        scope.launch {
            combine(memes.content, line.state) { content, queue ->
                MemesState(
                    library = content.state,
                    items = content.memes.map { MemeItem(it.reward, it.title) },
                    playing = queue.playing,
                    waiting = queue.waiting,
                    dropped = queue.dropped,
                )
            }.collect { current.value = it }
        }
        scope.launch { memes.content.collect { warmUp() } }
    }

    override fun order(order: RewardOrder) = act {
        val meme = find(order.rewardId)
        val message = if (meme?.speak == true) messages.of(order.userName, order.text) else null
        if (known.memesEnabled) line.order(order, meme, message) else tell(order, MemeFate.STOPPED)
    }

    override suspend fun withdraw(orderId: String): Boolean = scope.async { line.withdraw(orderId) }.await()

    override fun air(state: AirState, unseenMs: Long) = act {
        air = state
        memes.hold(state != AirState.OFF)
        line.air(state, unseenMs)
        warmUp()
    }

    override fun rewards(all: List<RewardInfo>?) = act {
        val isNew = all != null && all != rewards
        rewards = all
        if (isNew) update()
    }

    override fun refresh(allowMetered: Boolean) = act { update(allowMetered) }

    override fun tryOut(rewardId: String) {
        scope.launch {
            val meme = find(rewardId) ?: return@launch
            line.probe(meme, if (meme.speak) messages.sample() else null)
        }
    }

    override suspend fun sample(): ByteArray? =
        memes.content.value.memes.filter { it.frames != null }.minByOrNull { it.full }?.let { player.firstFrame(it) }

    override fun skip() = act { line.skip() }

    override fun stop() = act { line.stopAll() }

    private fun changed(settings: StreamSettings) {
        val previous = known
        known = settings
        player.place(settings.memesPlace)
        if (!settings.memesEnabled) {
            line.stop()
            memes.cancel()
        }
        warmUp()
        // включили мемы или отсканировали код другого сервера. Домашний адрес меняется и сам — это не повод
        val isServerNew = settings.memeServer()?.copy(home = null) != previous.memeServer()?.copy(home = null)
        if (isServerNew || !previous.memesEnabled) update()
    }

    private fun update(allowMetered: Boolean = false) {
        if (known.memesEnabled) memes.refresh(allowMetered)
    }

    private fun warmUp() = player.keepReady(known.memesEnabled && air != AirState.OFF && memes.content.value.memes.isNotEmpty())

    private fun find(rewardId: String): Meme? = memes.content.value.memes.firstOrNull { it.reward == rewardId }

    private fun tell(order: RewardOrder, fate: MemeFate) {
        fates.tryEmit(MemeOutcome(order.id, order.rewardId, fate))
    }

    private fun act(block: () -> Unit) {
        scope.launch { block() }
    }
}
