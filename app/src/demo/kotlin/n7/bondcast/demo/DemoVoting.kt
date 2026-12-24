package n7.bondcast.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchVote
import n7.bondcast.chat.twitch.TwitchVoting
import n7.bondcast.chat.twitch.VoteOption
import n7.bondcast.chat.twitch.VoteStatus
import n7.bondcast.chat.twitch.VoteTrouble
import n7.bondcast.chat.twitch.VotingState

/** Голосование без Twitch: ставки растут сами, отказов нет. Начальный вид — [DemoScene.vote]. */
internal class DemoVoting(scene: DemoScene, private val scope: CoroutineScope) : TwitchVoting {

    override val state = MutableStateFlow(
        when (scene.vote) {
            "login" -> VotingState(TwitchAccess.NEEDS_LOGIN)
            "refused" -> VotingState(TwitchAccess.READY, trouble = VoteTrouble.REJECTED)
            "open" -> VotingState(TwitchAccess.READY, vote("Кто выиграет спор?", listOf("Лена", "Дима"), 90))
            "locked" -> VotingState(TwitchAccess.READY, vote("Кто выиграет спор?", listOf("Лена", "Дима"), 0).copy(status = VoteStatus.LOCKED))
            else -> VotingState(TwitchAccess.READY)
        },
    )

    override fun start() {
        scope.launch {
            while (true) {
                delay(2_000)
                state.update { now ->
                    val vote = now.vote?.takeIf { it.status == VoteStatus.OPEN } ?: return@update now
                    if (System.currentTimeMillis() >= vote.endsAtMs) return@update now.copy(vote = vote.copy(status = VoteStatus.LOCKED))
                    now.copy(vote = vote.copy(options = vote.options.mapIndexed { i, o -> o.copy(points = o.points + 90 - i * 20) }))
                }
            }
        }
    }

    override fun refresh() = Unit

    override fun open(title: String, options: List<String>, seconds: Int) = answer { copy(vote = vote(title, options, seconds)) }

    override fun lock() = answer { copy(vote = vote?.copy(status = VoteStatus.LOCKED)) }

    override fun finish(winnerId: String) = end { copy(status = VoteStatus.RESOLVED, winnerId = winnerId) }

    override fun cancel() = end { copy(status = VoteStatus.CANCELED) }

    override fun forgetTrouble() = state.update { it.copy(trouble = null) }

    private fun end(change: TwitchVote.() -> TwitchVote) {
        answer { copy(vote = vote?.change()) }
        scope.launch {
            delay(8_600)
            state.update { if (it.vote?.isLive == false) it.copy(vote = null) else it }
        }
    }

    private fun answer(change: VotingState.() -> VotingState) {
        state.update { it.copy(isBusy = true, trouble = null) }
        scope.launch {
            delay(600)
            state.update { it.change().copy(isBusy = false) }
        }
    }

    private fun vote(title: String, options: List<String>, seconds: Int): TwitchVote {
        val now = System.currentTimeMillis()
        return TwitchVote("demo", title, options.mapIndexed { i, o -> VoteOption("$i", o) }, VoteStatus.OPEN, now, now + seconds * 1_000L)
    }
}
