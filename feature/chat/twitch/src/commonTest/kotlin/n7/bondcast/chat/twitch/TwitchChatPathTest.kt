package n7.bondcast.chat.twitch

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import n7.bondcast.chat.ChatEvent
import n7.bondcast.chat.ChatRole
import n7.bondcast.chat.ChatSource
import n7.bondcast.chat.ChatTarget
import n7.bondcast.chat.MessageFragment
import n7.bondcast.chat.impl.ChatPhase
import n7.bondcast.chat.impl.chatController
import n7.bondcast.secrets.SecretStore
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.settings.StreamSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Чат целиком: поддельный Twitch → EventSubConnection → TwitchChatSource → ChatController → messages.
 * Идёт и на iOS-симуляторе: там тот же движок Darwin, что в приложении.
 */
class TwitchChatPathTest {

    private val twitch = FakeTwitch()
    private val secrets = MemorySecrets()
    private val session by lazy { twitchSession(twitch.http, secrets, "client") }
    private val eventSub by lazy { EventSubConnection(session, twitch.http, "client", twitch.url) }
    private val settings = SettingsRepository(MemoryStore())
    private val chat by lazy { chatController(listOf(twitchChatSource(session, eventSub)), settings) }

    @AfterTest
    fun tearDown() {
        chat.close()
        eventSub.close()
        twitch.close()
    }

    private fun test(block: suspend () -> Unit): Unit = runBlocking { withTimeout(30_000) { block() } }

    private suspend fun setUp(change: StreamSettings.() -> StreamSettings = { this }) {
        settings.save(StreamSettings(chatEnabled = true).change())
    }

    /** Вошли, включили чат и дождались подписок. */
    private suspend fun open(change: StreamSettings.() -> StreamSettings = { this }): FakeTwitch.Connection {
        setUp(change)
        secrets.logIn()
        chat.setActive(true)
        return twitch.connections.receive().also { twitch.awaitSubscribed(it) }
    }

    private suspend fun awaitIds(vararg ids: String) {
        val seen = runCatching { withTimeout(10_000) { chat.messages.first { list -> list.map { it.id } == ids.toList() } } }
        assertTrue(seen.isSuccess, "ждали ${ids.toList()}, на экране ${chat.messages.value.map { it.id }}")
    }

    private suspend fun awaitLast(id: String): ChatEvent.Message = chat.messages.first { it.lastOrNull()?.id == id }.last()

    @Test
    fun `смайл значок и упоминание доходят до экрана`() = test {
        val line = open()
        line.send(
            FakeTwitch.chat(
                "m1", "@Streamer привет Kappa",
                fragments = listOf(FakeTwitch.mention("streamer", "Streamer"), FakeTwitch.text(" привет "), FakeTwitch.emote("25", "Kappa")).joinToString(","),
                badges = """{"set_id":"moderator","id":"1","info":""},{"set_id":"vip","id":"1","info":""}""",
            ),
        )
        val message = awaitLast("m1")
        assertEquals("User42", message.author.displayName)
        assertEquals(ChatRole.MODERATOR, message.author.primaryRole)
        assertEquals(listOf("https://badges/mod", null), message.author.badges.map { it.imageUrl })
        assertEquals(
            listOf(
                MessageFragment.Mention("7", "Streamer"),
                MessageFragment.Text(" привет "),
                MessageFragment.Emote("25", "Kappa", "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/1.0"),
            ),
            message.fragments,
        )
        assertEquals("@Streamer привет Kappa", message.text)
        assertEquals(false, message.action)
    }

    @Test
    fun `действие me — признак есть а служебной обёртки нет`() = test {
        val line = open()
        line.send(FakeTwitch.chat("m1", "\u0001ACTION машет рукой\u0001", fragments = FakeTwitch.text("машет рукой")))
        val message = awaitLast("m1")
        assertEquals("машет рукой", message.text)
        assertEquals(true, message.action)

        // без кусков остаётся только text — обёртка на экран попасть не должна
        line.send(FakeTwitch.chat("m2", "\u0001ACTION танцует\u0001", fragments = ""))
        assertEquals("танцует", awaitLast("m2").text)
    }

    @Test
    fun `русский текст эмодзи и очень длинное сообщение приходят без потерь`() = test {
        val line = open()
        val russian = "Ёжик в тумане — «привет» 👋🏽 👨‍👩‍👧‍👦 🇷🇺 100% \"кавычки\" \\ 'апостроф'"
        line.send(FakeTwitch.chat("m1", russian))
        assertEquals(russian, awaitLast("m1").text)
        val long = "Щ🔥".repeat(5_000)
        line.send(FakeTwitch.chat("m2", long))
        assertEquals(long, awaitLast("m2").text)
    }

    @Test
    fun `команды спрятаны пока эксперт не разрешит`() = test {
        val line = open { copy(expertMode = true) }
        line.send(FakeTwitch.chat("m1", "!steps"))
        line.send(FakeTwitch.chat("m2", "  !uptime"))
        line.send(FakeTwitch.chat("m3", "привет!"))
        awaitIds("m3")
        settings.save(settings.settings.first().copy(chatHideCommands = false))
        delay(300)
        line.send(FakeTwitch.chat("m4", "!steps"))
        awaitIds("m3", "m4")
    }

    @Test
    fun `повтор того же сообщения показан один раз`() = test {
        val line = open()
        repeat(3) { line.send(FakeTwitch.chat("m1", "привет")) }
        line.send(FakeTwitch.chat("m2", "конец"))
        awaitIds("m1", "m2")
    }

    @Test
    fun `удаление бан и очистка убирают строки с экрана`() = test {
        val line = open()
        listOf("a1" to "10", "b1" to "20", "a2" to "10", "c1" to "30").forEach { (id, author) -> line.send(FakeTwitch.chat(id, id, author = author)) }
        awaitIds("a1", "b1", "a2", "c1")
        line.send(FakeTwitch.delete("c1"))
        awaitIds("a1", "b1", "a2")
        line.send(FakeTwitch.ban("10"))
        awaitIds("b1")
        line.send(FakeTwitch.clear())
        awaitIds()
        line.send(FakeTwitch.chat("d1", "после очистки"))
        awaitIds("d1")
    }

    @Test
    fun `остаются последние по лимиту`() = test {
        val line = open { copy(expertMode = true, chatMessageLimit = 5) }
        repeat(12) { line.send(FakeTwitch.chat("m$it", "текст $it")) }
        awaitIds("m7", "m8", "m9", "m10", "m11")
    }

    @Test
    fun `автостирание убирает старые а свежие оставляет`() = test {
        secrets.logIn()
        // сообщение со словом «давно» пришло полминуты назад
        val source = twitchChatSource(session, eventSub)
        val aged = object : ChatSource by source {
            override fun connect(target: ChatTarget): Flow<ChatEvent> = source.connect(target).map { event ->
                if (event is ChatEvent.Message && event.text == "давно") event.copy(timestampMs = event.timestampMs - 29_000) else event
            }
        }
        val chat = chatController(listOf(aged), settings)
        try {
            setUp { copy(expertMode = true, chatAutoEraseEnabled = true) }
            chat.setActive(true)
            val line = twitch.connections.receive().also { twitch.awaitSubscribed(it) }
            line.send(FakeTwitch.chat("old", "давно"))
            line.send(FakeTwitch.chat("new", "только что"))
            chat.messages.first { list -> list.map { it.id } == listOf("old", "new") }
            chat.messages.first { list -> list.map { it.id } == listOf("new") }
        } finally {
            chat.close()
        }
    }

    @Test
    fun `чужой канал не смешивается со своим`() = test {
        val line = open { copy(chatChannel = "guest") }
        line.send(FakeTwitch.chat("own", "из своего", channel = FakeTwitch.SELF))
        line.send(FakeTwitch.chat("m1", "из чужого", channel = FakeTwitch.GUEST))
        awaitIds("m1")
    }

    @Test
    fun `битое сообщение не роняет чат`() = test {
        val line = open()
        line.send(FakeTwitch.event("channel.chat.message", """"message_id":"bad","chatter_user_id":"42""""))
        line.send(FakeTwitch.chat("bad2", "x", fragments = """{"type":"emote","text":"Kappa","emote":null}"""))
        line.send(FakeTwitch.KEEPALIVE)
        line.send(FakeTwitch.chat("m1", "дальше"))
        awaitLast("m1")
    }

    @Test
    fun `поток сообщений доходит целиком и по порядку`() = test {
        val line = open { copy(expertMode = true, chatMessageLimit = 200) }
        // 40 в секунду пять секунд подряд
        repeat(200) {
            line.send(FakeTwitch.chat("m$it", "сообщение $it"))
            delay(25)
        }
        awaitIds(*Array(200) { "m$it" })
    }

    @Test
    fun `переезд на новый сервер не теряет сообщений`() = test {
        val old = open()
        // ответ на последнюю подписку ещё в пути: переехали бы без него — создали бы её второй раз
        eventSub.state.first { it == EventSubState.Live }
        // Twitch шлёт в старое соединение, пока новое не поздоровалось
        twitch.welcomeAllowed.value = false
        old.send(FakeTwitch.chat("a", "до переезда"))
        old.send(FakeTwitch.reconnect(twitch.url))
        twitch.opened.first { it == 2 }
        old.send(FakeTwitch.chat("b", "во время переезда"))
        awaitIds("a", "b")
        twitch.welcomeAllowed.value = true
        twitch.connections.receive().send(FakeTwitch.chat("c", "после переезда"))
        awaitIds("a", "b", "c")
        old.gone.first { it }
        // подписки переезжают сами: заново их создавать нельзя
        assertEquals(4, twitch.subscriptions.value.size)
        eventSub.state.first { it == EventSubState.Live }
    }

    @Test
    fun `после обрыва подписки создаются заново и чат идёт дальше`() = test {
        val first = open()
        first.send(FakeTwitch.chat("m1", "до обрыва"))
        awaitIds("m1")
        first.drop()
        val second = twitch.connections.receive()
        twitch.awaitSubscribed(second)
        second.send(FakeTwitch.chat("m2", "после обрыва"))
        awaitIds("m1", "m2")
    }

    @Test
    fun `чат открыли до входа — после входа он оживает сам`() = test {
        setUp()
        chat.setActive(true)
        chat.phase.first { it == ChatPhase.UNAVAILABLE }
        session.startDeviceLogin()
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line)
        line.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
        session.logout()
        chat.phase.first { it == ChatPhase.UNAVAILABLE }
    }

    @Test
    fun `чат открыли без сети — подключается когда сеть появилась`() = test {
        twitch.offline = true
        setUp { copy(chatChannel = "guest") }
        secrets.logIn()
        chat.setActive(true)
        delay(1_500)
        twitch.offline = false
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line)
        line.send(FakeTwitch.chat("m1", "привет", channel = FakeTwitch.GUEST))
        awaitIds("m1")
    }

    @Test
    fun `сеть моргнула при подписке — чат не остаётся немым`() = test {
        twitch.dropNextSubscription = true
        setUp()
        secrets.logIn()
        chat.setActive(true)
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line)
        line.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
    }

    /** Меняет канал на чужой, пока чат уже подключён. */
    private suspend fun switchToGuest() = settings.save(settings.settings.first().copy(chatChannel = "guest"))

    @Test
    fun `сеть моргнула при смене канала — новый канал не молчит`() = test {
        val line = open()
        twitch.dropNextSubscription = true
        switchToGuest()
        twitch.awaitSubscribed(line, count = 8)
        line.send(FakeTwitch.chat("m1", "из нового канала", channel = FakeTwitch.GUEST))
        awaitIds("m1")
        // хватило повтора: рабочее соединение не рвали
        assertEquals(1, twitch.opened.value)
    }

    @Test
    fun `временный отказ Twitch — подписка повторяется`() = test {
        val answers = ArrayDeque(listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.ServiceUnavailable, HttpStatusCode.Unauthorized))
        twitch.refusal = { type -> if (type == "channel.chat.message") answers.removeFirstOrNull() else null }
        val line = open()
        line.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
        assertEquals(1, twitch.opened.value)
        assertEquals(7, twitch.asked.value.size)
    }

    @Test
    fun `окончательный отказ не повторяется и не мешает остальным подпискам`() = test {
        twitch.refusal = { type -> HttpStatusCode.Forbidden.takeIf { type == "channel.chat.clear" } }
        setUp()
        secrets.logIn()
        chat.setActive(true)
        val line = twitch.connections.receive()
        eventSub.state.first { it == EventSubState.Live }
        line.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
        delay(2_500)
        assertEquals(4, twitch.asked.value.size)
    }

    @Test
    fun `токен не обновился в момент подписки — подписка повторяется`() = test {
        secrets.logIn()
        var misses = 2
        val flaky = object : TwitchSession by session {
            override suspend fun accessToken(): String? = if (misses-- > 0) null else session.accessToken()
        }
        val eventSub = EventSubConnection(flaky, twitch.http, "client", twitch.url)
        val chat = chatController(listOf(twitchChatSource(session, eventSub)), settings)
        try {
            setUp()
            chat.setActive(true)
            val line = twitch.connections.receive()
            twitch.awaitSubscribed(line)
            line.send(FakeTwitch.chat("m1", "привет"))
            chat.messages.first { list -> list.map { it.id } == listOf("m1") }
        } finally {
            chat.close()
            eventSub.close()
        }
    }

    @Test
    fun `переезд посреди повторов — на новом месте создаётся только недостающее`() = test {
        twitch.refusal = { type -> HttpStatusCode.ServiceUnavailable.takeIf { type == "channel.chat.message" } }
        setUp()
        secrets.logIn()
        chat.setActive(true)
        val old = twitch.connections.receive()
        twitch.awaitSubscribed(old, count = 3)
        old.send(FakeTwitch.reconnect(twitch.url))
        val line = twitch.connections.receive()
        // пока старое живо, повтор успел бы подписаться и на нём
        old.gone.first { it }
        twitch.refusal = { null }
        twitch.awaitSubscribed(line, count = 1)
        line.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
        assertEquals(4, twitch.subscriptions.value.size)
    }

    @Test
    fun `вышел и вошёл другим — новое соединение и сообщение доходит`() = test {
        val first = open()
        session.logout()
        // вышел — прежнее соединение закрыто, а не живёт с чужими подписками
        first.gone.first { it }
        eventSub.state.first { it == EventSubState.Idle }
        twitch.account = "77"
        session.startDeviceLogin()
        val second = twitch.connections.receive()
        twitch.awaitSubscribed(second)
        second.send(FakeTwitch.chat("m1", "привет", channel = "77"))
        awaitIds("m1")
        assertEquals(8, twitch.asked.value.size)
    }

    @Test
    fun `вошёл другим без выхода — соединение тоже новое`() = test {
        val first = open()
        twitch.account = "77"
        session.startDeviceLogin()
        val second = twitch.connections.receive()
        first.gone.first { it }
        twitch.awaitSubscribed(second)
        second.send(FakeTwitch.chat("m1", "привет", channel = "77"))
        awaitIds("m1")
    }

    @Test
    fun `вышел и вошёл тем же — чат снова идёт`() = test {
        open()
        session.logout()
        chat.phase.first { it == ChatPhase.UNAVAILABLE }
        session.startDeviceLogin()
        val second = twitch.connections.receive()
        twitch.awaitSubscribed(second)
        second.send(FakeTwitch.chat("m1", "привет"))
        awaitIds("m1")
    }

    @Test
    fun `токен протух и сети нет — это не выход из аккаунта`() = test {
        twitch.offline = true
        setUp()
        secrets.logIn(expiresAtMs = 0)
        chat.setActive(true)
        delay(1_500)
        assertEquals(ChatPhase.CONNECTING, chat.phase.value)
        twitch.offline = false
        twitch.awaitSubscribed(twitch.connections.receive())
    }
}

internal class MemorySecrets : SecretStore {
    private val values = mutableMapOf<String, String>()
    override fun read(key: String): String? = values[key]
    override fun write(key: String, value: String) {
        values[key] = value
    }

    override fun clear(key: String) {
        values.remove(key)
    }

    fun logIn(expiresAtMs: Long = Long.MAX_VALUE, scopes: Set<String> = emptySet()) =
        TokenStoreImpl(this).save(TwitchTokens(FakeTwitch.TOKEN + FakeTwitch.SELF, "refresh", FakeTwitch.SELF, "streamer", scopes, expiresAtMs))
}

private class MemoryStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}
