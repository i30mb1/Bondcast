package n7.bondcast.chat.twitch

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import n7.bondcast.chat.ChatAuthor
import n7.bondcast.chat.ChatBadge
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatPlatform
import n7.bondcast.chat.ChatRole
import n7.bondcast.chat.MessageFragment
import kotlin.time.Clock

/** Разбор тела channel.chat.message в доменное [ChatEvent.Message]. */
internal object ChatMessageParser {

    fun message(event: JsonObject, badgeUrls: Map<String, String> = emptyMap()): ChatEvent.Message {
        val badges = parseBadges(event.optArray("badges"), badgeUrls)
        val roles = badges.mapNotNull { roleFor(it.setId) }.toSet()
        val name = event.optString("chatter_user_name").ifBlank { event.optString("chatter_user_login") }
        val message = event.obj("message")
        // действие /me Twitch отмечает только обёрткой в text, в кусках её нет
        val text = message.optString("text")
        val action = text.startsWith(ACTION_PREFIX)
        return ChatEvent.Message(
            platform = ChatPlatform.TWITCH,
            id = event.string("message_id"),
            author = ChatAuthor(
                id = event.string("chatter_user_id"),
                displayName = name,
                color = parseColor(event.optString("color")),
                roles = roles,
                badges = badges,
            ),
            fragments = parseFragments(message.optArray("fragments"), if (action) text.removePrefix(ACTION_PREFIX).removeSuffix(ACTION_SUFFIX) else text),
            timestampMs = Clock.System.now().toEpochMilliseconds(),
            action = action,
            replyToId = event.optObj("reply")?.optString("parent_message_id")?.ifBlank { null },
        )
    }

    private fun parseFragments(fragments: JsonArray?, fallback: String): List<MessageFragment> {
        if (fragments == null || fragments.isEmpty()) return listOf(MessageFragment.Text(fallback))
        return fragments.objects().map { fragment ->
            val text = fragment.optString("text")
            when (fragment.optString("type")) {
                "emote" -> {
                    val id = fragment.obj("emote").string("id")
                    MessageFragment.Emote(id = id, name = text, imageUrl = emoteUrl(id))
                }

                "mention" -> {
                    val mention = fragment.obj("mention")
                    MessageFragment.Mention(
                        userId = mention.optString("user_id").ifBlank { null },
                        name = mention.optString("user_name").ifBlank { mention.optString("user_login") },
                    )
                }

                else -> MessageFragment.Text(text)
            }
        }
    }

    private fun parseBadges(badges: JsonArray?, badgeUrls: Map<String, String>): List<ChatBadge> {
        if (badges == null) return emptyList()
        return badges.objects().map { badge ->
            val setId = badge.string("set_id")
            val version = badge.optString("id")
            ChatBadge(
                setId = setId,
                version = version.ifBlank { null },
                imageUrl = badgeUrls["$setId/$version"],
            )
        }
    }

    private fun parseColor(hex: String): Int? {
        val cleaned = hex.removePrefix("#")
        if (cleaned.length != 6) return null
        return runCatching { (0xFF shl 24) or cleaned.toInt(16) }.getOrNull()
    }

    private fun roleFor(setId: String): ChatRole? = when (setId) {
        "broadcaster" -> ChatRole.OWNER
        "moderator" -> ChatRole.MODERATOR
        "staff", "admin", "global_mod" -> ChatRole.STAFF
        "founder" -> ChatRole.FOUNDER
        "vip" -> ChatRole.VIP
        "subscriber" -> ChatRole.SUBSCRIBER
        "partner" -> ChatRole.VERIFIED
        else -> null
    }

    private fun emoteUrl(id: String): String = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/1.0"

    private const val ACTION_PREFIX = "\u0001ACTION "
    private const val ACTION_SUFFIX = "\u0001"
}
