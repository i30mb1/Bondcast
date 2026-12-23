package n7.bondcast.chat.twitch

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import n7.bondcast.logging.Log
import kotlin.math.min

/**
 * Подписки одного пользователя в живой сессии EventSub: создаёт всё, чего в ней ещё нет, и повторяет сорвавшееся.
 *
 * Без повтора сессия оставалась бы подключённой, но немой. Остальные подписки при повторе не страдают.
 */
internal class EventSubSubscriber(
    private val api: TwitchApi,
    private val session: TwitchSession,
    private val registry: StateFlow<List<EventSubSubscription>>,
    private val userId: String,
) {

    // созданные и отклонённые насовсем: при плавном переезде сессии заново их не создаём
    private var settled = emptySet<EventSubSubscription>()

    /** Новая сессия пуста — подписки нужны заново. */
    fun reset() {
        settled = emptySet()
    }

    /** Работает, пока жива сессия; [onReady] — когда создано всё, что просили. */
    suspend fun run(sessionId: String, onReady: () -> Unit) {
        var failures = 0
        while (true) {
            val known = registry.value
            val failed = known.filter { it.userId == userId && it !in settled }.filterNot { subscription ->
                settle(subscription, sessionId).also { if (it) settled += subscription }
            }
            if (failed.isEmpty()) {
                failures = 0
                onReady()
                registry.first { it != known }
            } else {
                // новую подписку создаём сразу, не дожидаясь конца паузы
                withTimeoutOrNull(min(MAX_DELAY_MS, FIRST_DELAY_MS shl min(failures++, SHIFT_CAP))) { registry.first { it != known } }
            }
        }
    }

    /** false — сбой временный, надо повторить. */
    private suspend fun settle(subscription: EventSubSubscription, sessionId: String): Boolean {
        val code = try {
            val token = session.accessToken()
            // токена нет или он уже чужой: выйдут из аккаунта — сессию закроют, а пока это просто нет сети
            if (token == null || session.userId != userId) {
                Log.w(TAG, "нет токена — подписка ${subscription.type} не создана")
                return false
            }
            api.createEventSubSubscription(token, subscription.type, subscription.version, subscription.condition, sessionId)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "подписка ${subscription.type} не создана: $e")
            return false
        }
        val created = code in 200..299 || code == ALREADY_EXISTS
        Log.i(TAG, "подписка ${subscription.type}: ${if (created) "создана" else "не создана ($code)"}")
        return created || !isTemporary(code)
    }

    private fun isTemporary(code: Int): Boolean = code >= 500 || code == UNAUTHORIZED || code == REQUEST_TIMEOUT || code == TOO_MANY_REQUESTS

    private companion object {
        const val TAG = "EventSubConn"
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 30_000L
        const val SHIFT_CAP = 5
        const val UNAUTHORIZED = 401
        const val REQUEST_TIMEOUT = 408
        const val ALREADY_EXISTS = 409
        const val TOO_MANY_REQUESTS = 429
    }
}
