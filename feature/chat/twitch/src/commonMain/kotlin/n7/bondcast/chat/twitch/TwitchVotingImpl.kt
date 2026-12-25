package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.logging.Log
import kotlin.concurrent.Volatile
import kotlin.math.min
import kotlin.time.Clock

internal class TwitchVotingImpl(
    private val session: TwitchSession,
    private val connection: EventSubConnection,
    private val api: VotingApi,
    private val resultMs: Long = RESULT_MS,
) : TwitchVoting {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = MutableStateFlow(false)
    private val asked = MutableStateFlow(0)

    /** По одной просьбе за раз: ответ на старый вопрос не должен лечь поверх новой команды. */
    private val turn = Mutex()

    /** Последнее законченное. */
    @Volatile
    private var endedId: String? = null

    /** Чьё сейчас [state]. */
    private var owner = session.authState.value.access to session.userId
    private val _state = MutableStateFlow(VotingState(owner.first))
    override val state: StateFlow<VotingState> = _state.asStateFlow()

    private val TwitchAuthState.access get() = accessTo(TwitchConfig.SCOPE_PREDICTIONS)

    override fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.notifications.collect(::onNotification) }
        connection.start()
        scope.launch { follow() }
    }

    override fun refresh() {
        asked.update { it + 1 }
    }

    override fun forgetTrouble() = _state.update { it.copy(trouble = null) }

    override fun open(title: String, options: List<String>, seconds: Int) = command {
        when (val reply = api.open(title, options, seconds)) {
            is VoteReply.Done -> null.also { put(reply.value) }

            // прошлая попытка могла дойти, а ответ на неё — потеряться: тогда это оно и идёт
            is VoteReply.Refused -> {
                load()
                val live = live()
                if (live == null) reply.why else VoteTrouble.BUSY.takeIf { live.title != title }
            }

            is VoteReply.Failed -> {
                Log.w(TAG, "ответа на запуск нет: ${reply.cause}")
                load()
                VoteTrouble.OFFLINE.takeIf { live()?.title != title }
            }
        }
    }

    override fun lock() = end(VoteStatus.LOCKED)

    override fun finish(winnerId: String) = end(VoteStatus.RESOLVED, winnerId)

    override fun cancel() = end(VoteStatus.CANCELED)

    private fun end(status: VoteStatus, winnerId: String? = null) {
        val id = live()?.id ?: return
        command {
            when (val reply = api.end(id, status, winnerId)) {
                is VoteReply.Done -> null.also { put(reply.value) }
                is VoteReply.Refused -> reply.why.unlessReached(id, status)
                is VoteReply.Failed -> VoteTrouble.OFFLINE.unlessReached(id, status).also { Log.w(TAG, "ответа на $status нет: ${reply.cause}") }
            }
        }
    }

    /** Просьба могла дойти без ответа, а закончить могли и на сайте: чем кончилось, знает Twitch. */
    private suspend fun VoteTrouble.unlessReached(id: String, status: VoteStatus): VoteTrouble? {
        load()
        val now = live() ?: return null
        return takeIf { now.id == id && now.status < status }
    }

    private fun live(): TwitchVote? = _state.value.vote?.takeIf { it.isLive }

    /** Второе нажатие, пока ждём ответа на первое, ничего не делает. */
    private fun command(block: suspend () -> VoteTrouble?) {
        if (_state.getAndUpdate { it.copy(isBusy = true, trouble = null) }.isBusy) return
        val userId = session.userId
        scope.launch {
            var trouble: VoteTrouble? = VoteTrouble.OFFLINE
            try {
                trouble = turn.withLock { block() }
            } finally {
                // пока ждали, могли войти в другой аккаунт: его состояние уже своё
                _state.update { if (session.userId == userId) it.copy(isBusy = false, trouble = trouble) else it }
                refresh()
            }
        }
    }

    private suspend fun follow() {
        session.authState.map { it.access to session.userId }.distinctUntilChanged().collectLatest { now ->
            val (access, userId) = now
            // вход тот же, что при создании: команда могла обогнать нас, её ответ не стираем
            if (now != owner) _state.value = VotingState(access)
            owner = now
            if (access != TwitchAccess.READY || userId == null) return@collectLatest
            TYPES.keys.forEach { type ->
                connection.register(EventSubSubscription(type, "1", buildJsonObject { put("broadcaster_user_id", userId) }, userId))
            }
            coroutineScope {
                // события, пришедшие в разрыв, Twitch не повторяет
                launch { connection.state.collect { if (it == EventSubState.Live) refresh() } }
                watch()
            }
        }
    }

    private suspend fun watch() {
        var failures = 0
        while (true) {
            val seen = asked.value
            failures = if (turn.withLock { load() }) 0 else failures + 1
            val pause = if (failures > 0) min(MAX_DELAY_MS, FIRST_DELAY_MS shl min(failures - 1, SHIFT_CAP)) else pause()
            if (pause == null) asked.first { it != seen } else withTimeoutOrNull(pause) { asked.first { it != seen } }
        }
    }

    /** Когда спросить снова, если события молчат; null — ждать нечего. */
    private fun pause(): Long? {
        val vote = live() ?: return null
        if (vote.status == VoteStatus.LOCKED) return CHECK_MS
        return (vote.endsAtMs - Clock.System.now().toEpochMilliseconds() + AFTER_END_MS).coerceIn(MIN_CHECK_MS, CHECK_MS)
    }

    /** false — спросить не вышло, надо повторить. Отказ повторять незачем. */
    private suspend fun load(): Boolean {
        val userId = session.userId
        val reply = api.last()
        if (session.userId != userId) return true
        when (reply) {
            is VoteReply.Done -> reply.value?.let(::put)
            is VoteReply.Refused -> Log.w(TAG, "голосования не отдают: ${reply.why}")
            is VoteReply.Failed -> Log.w(TAG, "голосование не узнали: ${reply.cause}")
        }
        return reply !is VoteReply.Failed
    }

    private fun put(fresh: TwitchVote) {
        val before = _state.getAndUpdate { it.with(fresh) }.vote
        val after = _state.value.vote
        if (after == null || after.isLive || before == after) return
        // итог показали — и хватит
        scope.launch {
            delay(resultMs)
            _state.update { if (it.vote?.id == after.id) it.copy(vote = null) else it }
        }
    }

    private fun VotingState.with(fresh: TwitchVote): VotingState {
        val old = vote
        return when {
            // уже законченное, которого здесь не видели, показывать незачем; опоздавшее событие его не воскресит
            old == null -> if (fresh.isLive && fresh.id != endedId) copy(vote = fresh, trouble = null) else this
            old.id != fresh.id -> when {
                fresh.startedAtMs <= old.startedAtMs -> this
                else -> copy(vote = fresh.takeIf { it.isLive }, trouble = null)
            }

            fresh.status < old.status -> this
            else -> copy(vote = fresh.after(old), trouble = trouble.takeIf { fresh.status == old.status })
        }.also { if (!fresh.isLive) endedId = fresh.id }
    }

    /** Ставки только растут, а ответы приходят вперемешку: меньшее число — просто старое. */
    private fun TwitchVote.after(old: TwitchVote): TwitchVote {
        val points = old.options.associate { it.id to it.points }
        return copy(
            options = options.map { it.copy(points = maxOf(it.points, points[it.id] ?: 0)) },
            endsAtMs = if (status == VoteStatus.OPEN) endsAtMs else old.endsAtMs,
        )
    }

    private fun onNotification(note: EventSubNotification) {
        val status = TYPES[note.type] ?: return
        runCatching {
            // «закончено» — это и победитель, и отмена
            val isCanceled = note.event.optString("status") == "canceled"
            put(VotingApi.vote(note.event, if (isCanceled) VoteStatus.CANCELED else status))
            if (note.type == BEGIN) refresh()
        }.onFailure { Log.w(TAG, "не разобрали ${note.type} из сообщения ${note.messageId}: $it") }
    }

    private companion object {
        const val TAG = "TwitchVoting"
        const val BEGIN = "channel.prediction.begin"
        val TYPES = mapOf(
            BEGIN to VoteStatus.OPEN,
            "channel.prediction.progress" to VoteStatus.OPEN,
            "channel.prediction.lock" to VoteStatus.LOCKED,
            "channel.prediction.end" to VoteStatus.RESOLVED,
        )
        const val RESULT_MS = 8_000L
        const val CHECK_MS = 30_000L
        const val MIN_CHECK_MS = 5_000L
        const val AFTER_END_MS = 1_500L
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 60_000L
        const val SHIFT_CAP = 6
    }
}
