package n7.bondcast.chat.twitch

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import n7.bondcast.chat.ChatCapabilities
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatPlatform
import n7.bondcast.chat.ChatSource
import n7.bondcast.chat.ChatTarget
import n7.bondcast.chat.ConnectionState
import n7.bondcast.chat.ModerationKind
import n7.bondcast.logging.Log

internal class TwitchChatSourceImpl(
    private val session: TwitchSession,
    private val connection: EventSubConnection,
) : ChatSource {

    override val platform: ChatPlatform = ChatPlatform.TWITCH

    override val capabilities: ChatCapabilities = ChatCapabilities(
        needsAuth = true,
        anonymousRead = false,
        emoteImages = true,
        badgeImages = false,
        moderationReliable = true,
        chatHistory = false,
        polling = false,
    )

    override fun connect(target: ChatTarget): Flow<ChatEvent> = flow {
        emit(connection(ConnectionState.Connecting))
        val self = session.userId ?: session.resolveUserId(null)
        val token = session.accessToken()
        // вход есть, а токен не обновился — это нет сети, а не выход из аккаунта
        if (token == null && session.userId != null) throw IOException("токен Twitch не обновился")
        if (self == null || token == null) {
            emit(connection(ConnectionState.Unavailable("нужен вход в Twitch")))
            return@flow
        }
        var found = session.resolveUserId(target.channel.ifBlank { null })
        while (found == null) {
            // чужой канал не нашёлся: показать вместо него свой чат под чужим именем нельзя
            emit(connection(ConnectionState.Unavailable("нет такого канала")))
            delay(UNKNOWN_CHANNEL_PAUSE_MS)
            found = session.resolveUserId(target.channel)
        }
        val broadcasterId = found
        // значки канала (меч мода, саб/VIP и т.д.) — резолвим id в картинки один раз на подключение
        val badgeUrls = session.chatBadges(broadcasterId)

        connection.start()
        CHAT_SUBSCRIPTIONS.forEach { (type, version) ->
            connection.register(EventSubSubscription(type, version, condition(broadcasterId, self), self))
        }
        emit(connection(ConnectionState.Live))

        val seen = LinkedHashSet<String>()
        connection.notifications
            .filter { it.event.optString("broadcaster_user_id") == broadcasterId }
            .collect { note -> parse(note, seen, badgeUrls)?.let { emit(it) } }
    }

    // одно непонятное уведомление пропускаем: из-за него не должен вставать весь чат
    private fun parse(note: EventSubNotification, seen: LinkedHashSet<String>, badgeUrls: Map<String, String>): ChatEvent? =
        runCatching { map(note, seen, badgeUrls) }
            .onFailure { Log.w(TAG, "не разобрали ${note.type}: $it") }
            .getOrNull()

    private fun map(note: EventSubNotification, seen: LinkedHashSet<String>, badgeUrls: Map<String, String>): ChatEvent? = when (note.type) {
        "channel.chat.message" -> {
            val id = note.event.string("message_id")
            if (seen.add(id)) {
                if (seen.size > DEDUP_LIMIT) {
                    seen.iterator().apply {
                        next()
                        remove()
                    }
                }
                ChatMessageParser.message(note.event, badgeUrls)
            } else {
                null
            }
        }

        "channel.chat.message_delete" ->
            moderation(ModerationKind.DeleteMessage(note.event.string("message_id")))

        "channel.chat.clear_user_messages" ->
            moderation(ModerationKind.BanUser(note.event.string("target_user_id")))

        "channel.chat.clear" -> moderation(ModerationKind.ClearChat)

        else -> null
    }

    private fun condition(broadcasterId: String, userId: String): JsonObject = buildJsonObject {
        put("broadcaster_user_id", broadcasterId)
        put("user_id", userId)
    }

    private fun connection(state: ConnectionState): ChatEvent = ChatEvent.Connection(ChatPlatform.TWITCH, state)

    private fun moderation(kind: ModerationKind): ChatEvent = ChatEvent.Moderation(ChatPlatform.TWITCH, kind)

    private companion object {
        const val TAG = "TwitchChatSource"
        const val DEDUP_LIMIT = 512

        /** Имя могли и не дать из-за сбоя у Twitch: изредка спрашиваем снова. */
        const val UNKNOWN_CHANNEL_PAUSE_MS = 30_000L
        val CHAT_SUBSCRIPTIONS = listOf(
            "channel.chat.message" to "1",
            "channel.chat.message_delete" to "1",
            "channel.chat.clear_user_messages" to "1",
            "channel.chat.clear" to "1",
        )
    }
}
