package n7.bondcast.ui.components

import n7.bondcast.chat.ChatAuthor
import n7.bondcast.chat.ChatBadge
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatPlatform
import n7.bondcast.chat.ChatRole
import n7.bondcast.chat.MessageFragment
import kotlin.test.Test
import kotlin.test.assertEquals

/** Что написано в строке чата, когда картинки есть и когда не загрузились. */
class ChatLineTest {

    private val message = ChatEvent.Message(
        platform = ChatPlatform.TWITCH,
        id = "m1",
        author = ChatAuthor("1", "Lena", roles = setOf(ChatRole.VIP), badges = listOf(ChatBadge("vip", "1", imageUrl = "badge"))),
        fragments = listOf(MessageFragment.Text("привет "), MessageFragment.Emote("25", "Kappa", "emote")),
        timestampMs = 0,
    )

    private fun line(message: ChatEvent.Message, broken: Set<String> = emptySet()) =
        chatLine(message, showNicknames = true, showBadges = true, broken = broken, onBroken = {})

    @Test
    fun `загруженные картинки стоят на своих местах`() {
        assertEquals(setOf("badge_vip_1", "25"), line(message).images.keys)
    }

    @Test
    fun `незагруженные заменены словами`() {
        val line = line(message, broken = setOf("badge", "emote"))
        assertEquals("[VIP] Lena: привет Kappa", line.text.text)
        assertEquals(emptySet(), line.images.keys)
    }

    @Test
    fun `действие me идёт за ником без двоеточия`() {
        val line = line(message.copy(action = true, fragments = listOf(MessageFragment.Text("машет рукой"))), broken = setOf("badge"))
        assertEquals("[VIP] Lena машет рукой", line.text.text)
    }
}
