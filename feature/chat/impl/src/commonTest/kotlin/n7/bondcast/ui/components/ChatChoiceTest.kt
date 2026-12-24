package n7.bondcast.ui.components

import n7.bondcast.settings.StreamSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatChoiceTest {

    @Test
    fun `имя канала понимаем в любом виде`() {
        for (typed in listOf("lena", " Lena ", "@lena", "https://www.twitch.tv/lena", "twitch.tv/lena/", "https://twitch.tv/Lena?sr=a")) {
            assertEquals("lena", StreamSettings().withOtherChat(typed).chatChannel, typed)
        }
    }

    @Test
    fun `свой чат не забывает чужой канал`() {
        val own = StreamSettings().withOtherChat("lena").withOwnChat()
        assertEquals("", own.chatChannel)
        assertEquals("lena", own.chatOtherChannel)
    }

    @Test
    fun `выбранный чат сразу виден`() {
        assertTrue(StreamSettings(chatEnabled = false).withOwnChat().chatEnabled)
        assertTrue(StreamSettings(chatEnabled = false).withOtherChat("lena").chatEnabled)
    }

    @Test
    fun `стёртое имя возвращает свой чат`() {
        val cleared = StreamSettings().withOtherChat("lena").withOtherChat("  ")
        assertEquals("", cleared.chatChannel)
        assertEquals("", cleared.chatOtherChannel)
    }
}
