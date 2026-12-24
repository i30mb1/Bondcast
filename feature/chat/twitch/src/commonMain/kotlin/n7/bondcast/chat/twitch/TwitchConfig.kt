package n7.bondcast.chat.twitch

/**
 * Публичный (без секрета) Twitch-клиент. Client-ID не секрет и живёт в приложении.
 *
 * ВАЖНО: подставь свой Client-ID из https://dev.twitch.tv/console
 * (тип приложения — Public, OAuth-флоу — Device Code Flow).
 */
public object TwitchConfig {

    public const val CLIENT_ID: String = "ttdy2ki9ifcvexqh9n7rdab7prpqyx"

    /** Скоуп чтения чата через EventSub (не legacy IRC chat:read). */
    public const val SCOPE_CHAT_READ: String = "user:read:chat"

    /** Скоуп «кто сейчас в чате» (helix/chat/chatters) — счётчик и список зрителей. */
    public const val SCOPE_CHATTERS: String = "moderator:read:chatters"

    /** Скоуп чтения ключа трансляции (helix/streams/key) — для Twitch-напрямую в настройках. */
    public const val SCOPE_STREAM_KEY: String = "channel:read:stream_key"

    /** Скоуп наград и заказов за баллы канала — для мемов. */
    public const val SCOPE_REDEMPTIONS: String = "channel:manage:redemptions"

    /** Скоуп голосования за баллы: «Прогнозы» Twitch. */
    public const val SCOPE_PREDICTIONS: String = "channel:manage:predictions"

    /** О чём просим при входе — всё сразу, чтобы вход был один. */
    internal val LOGIN_SCOPES: List<String> = listOf(SCOPE_CHAT_READ, SCOPE_CHATTERS, SCOPE_STREAM_KEY, SCOPE_REDEMPTIONS, SCOPE_PREDICTIONS)

    public val isConfigured: Boolean get() = CLIENT_ID.isNotBlank()
}
