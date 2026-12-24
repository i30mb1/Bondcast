package n7.bondcast.chat.twitch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import n7.bondcast.logging.Log

internal class TwitchVotingWithLogging(private val origin: TwitchVoting) : TwitchVoting by origin {

    private val logScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        logScope.launch { origin.state.map { it.access }.distinctUntilChanged().collect { Log.i(TAG, "доступ → $it") } }
        logScope.launch { origin.state.map { it.vote?.status }.distinctUntilChanged().collect { Log.i(TAG, "голосование → ${it ?: "нет"}") } }
        logScope.launch { origin.state.map { it.trouble }.distinctUntilChanged().collect { if (it != null) Log.w(TAG, "не вышло: $it") } }
    }

    override fun open(title: String, options: List<String>, seconds: Int) {
        Log.i(TAG, "начать, ответов ${options.size}, $seconds с")
        origin.open(title, options, seconds)
    }

    override fun lock() {
        Log.i(TAG, "закончить приём")
        origin.lock()
    }

    override fun finish(winnerId: String) {
        Log.i(TAG, "победитель $winnerId")
        origin.finish(winnerId)
    }

    override fun cancel() {
        Log.i(TAG, "вернуть всем")
        origin.cancel()
    }

    private companion object {
        const val TAG = "TwitchVoting"
    }
}
