package n7.bondcast.chat.twitch

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import n7.bondcast.chat.ChatCapabilities
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatPlatform
import n7.bondcast.chat.ChatSource
import n7.bondcast.chat.ChatTarget
import n7.bondcast.chat.ConnectionState
import n7.bondcast.logging.Log
import kotlin.math.min

/**
 * Чат оживает сам: после входа в Twitch и когда вернулась сеть.
 *
 * Без этого чат, открытый до входа, молчал бы до перезапуска, а открытый без сети ронял бы приложение.
 */
internal class TwitchChatSourceWithRetry(
    private val origin: ChatSource,
    private val session: TwitchSession,
) : ChatSource {

    override val platform: ChatPlatform get() = origin.platform
    override val capabilities: ChatCapabilities get() = origin.capabilities

    override fun connect(target: ChatTarget): Flow<ChatEvent> = session.authState
        .map { (it as? TwitchAuthState.LoggedIn)?.login }
        .distinctUntilChanged()
        .flatMapLatest {
            origin.connect(target).retryWhen { cause, attempt ->
                if (cause !is Exception) return@retryWhen false
                Log.w(TAG, "чат не подключился: $cause")
                emit(ChatEvent.Connection(platform, ConnectionState.Reconnecting))
                delay(min(MAX_DELAY_MS, FIRST_DELAY_MS shl min(attempt, SHIFT_CAP).toInt()))
                true
            }
        }

    private companion object {
        const val TAG = "TwitchChatSource"
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 30_000L
        const val SHIFT_CAP = 5L
    }
}
