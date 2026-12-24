package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.StateFlow
import n7.bondcast.secrets.SecretStore

/** Состояние авторизации Twitch для UI. */
public sealed interface TwitchAuthState {
    public data object LoggedOut : TwitchAuthState

    /**
     * Показать пользователю код и ссылку (twitch.tv/activate).
     *
     * @param attempt растёт с каждым повторным «Войти»: страницу пора открыть снова, код прежний.
     */
    public data class AwaitingCode(val userCode: String, val verificationUri: String, val attempt: Int = 0) : TwitchAuthState

    /**
     * @param scopes на что человек согласился при входе. У входа из прежних версий новых прав нет.
     * @param again идёт повторный вход, ради нового права: код показать надо, а прежний вход тем временем работает.
     * @param againFailed повторный вход сорвался, прежний на месте.
     */
    public data class LoggedIn(
        val login: String,
        val scopes: Set<String> = emptySet(),
        val again: AwaitingCode? = null,
        val againFailed: Boolean = false,
    ) : TwitchAuthState

    public data class Failed(val message: String) : TwitchAuthState
}

/** Код, который сейчас надо ввести на сайте, — и при первом входе, и при повторном. */
public val TwitchAuthState.pendingCode: TwitchAuthState.AwaitingCode?
    get() = when (this) {
        is TwitchAuthState.AwaitingCode -> this
        is TwitchAuthState.LoggedIn -> again
        else -> null
    }

/** Последняя попытка войти сорвалась, даже если прежний вход на месте. */
public val TwitchAuthState.isLoginFailed: Boolean
    get() = this is TwitchAuthState.Failed || this is TwitchAuthState.LoggedIn && againFailed

/** Кто сейчас в чате канала: общее число + имена (Twitch не отдаёт список зрителей видео — только чата). */
public data class TwitchChatters(
    val total: Int,
    val names: List<String>,
)

/**
 * Единый авторитет по токену Twitch (Device Code Flow). Владеет access/refresh,
 * обновляет их прозрачно; им пользуются чат, зрители и награды за баллы.
 */
public interface TwitchSession {

    public val authState: StateFlow<TwitchAuthState>

    /** id залогиненного пользователя (для условий EventSub-подписок). */
    public val userId: String?

    public val login: String?

    /**
     * Запускает DCF-логин: обновит [authState] на AwaitingCode, затем LoggedIn/Failed. Уже вошли — прежний вход работает, пока
     * новый не удастся, и остаётся, если его бросили.
     */
    public fun startDeviceLogin()

    public fun logout()

    /** Валидный access-токен (обновит при необходимости) или null, если не залогинен. */
    public suspend fun accessToken(): String?

    /** Twitch отверг [rejected], хотя срок не вышел: новый токен взамен. null — обновить не удалось. */
    public suspend fun accessTokenInsteadOf(rejected: String): String?

    /** id пользователя по логину; login == null — сам залогиненный. */
    public suspend fun resolveUserId(login: String?): String?

    /** Ключ трансляции канала — null, если не залогинен или токен без scope channel:read:stream_key. */
    public suspend fun streamKey(): String?

    /** Значки чата канала (set_id/version → url картинки): глобальные + канала. */
    public suspend fun chatBadges(broadcasterId: String): Map<String, String>

    /** Кто сейчас в чате: [moderatorId] — id залогиненного (должен быть бродкастер или мод канала). */
    public suspend fun chatters(broadcasterId: String, moderatorId: String): TwitchChatters?
}

/** Общая сборка сессии; платформенные фабрики подставляют свой HTTP-клиент и хранилище. */
internal fun twitchSession(
    http: HttpClient,
    store: SecretStore,
    clientId: String,
): TwitchSession = TwitchSessionWithLogging(
    TwitchSessionImpl(TwitchApi(http, clientId), TokenStoreImpl(store)),
)
