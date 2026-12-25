package n7.bondcast.chat.twitch

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** Голосование: поддельный Twitch → EventSubConnection → TwitchVoting. */
class TwitchVotingTest {

    private val twitch = FakeTwitch()
    private val votes = twitch.votes
    private val secrets = MemorySecrets()
    private val session by lazy { twitchSession(twitch.http, secrets, "client") }
    private val eventSub by lazy { EventSubConnection(session, twitch.http, "client", twitch.url) }
    private val voting: TwitchVoting by lazy {
        TwitchVotingImpl(session, eventSub, VotingApi(HelixAsk(session, TwitchApi(twitch.http, "client"), TwitchConfig.SCOPE_PREDICTIONS)), resultMs = 300)
    }

    @AfterTest
    fun tearDown() {
        eventSub.close()
        twitch.close()
    }

    private fun test(block: suspend CoroutineScope.() -> Unit): Unit = runBlocking { withTimeout(10_000, block) }

    private suspend fun open(): FakeTwitch.Connection {
        secrets.logIn(scopes = setOf(TwitchConfig.SCOPE_PREDICTIONS))
        voting.start()
        return twitch.connections.receive().also { twitch.awaitSubscribed(it, count = 4) }
    }

    private suspend fun until(what: (VotingState) -> Boolean): VotingState = voting.state.first(what)

    private suspend fun answered() = until { !it.isBusy }

    private suspend fun live(status: VoteStatus = VoteStatus.OPEN) = until { it.vote?.status == status && !it.isBusy }.vote!!

    @Test
    fun `от вопроса до победителя`() = test {
        open()
        voting.open("Кто выиграет спор?", listOf("Лена", "Дима"), 60)
        val vote = live()
        assertEquals(listOf("Лена", "Дима"), vote.options.map { it.title })
        assertEquals(60_000, vote.endsAtMs - vote.startedAtMs)
        assertEquals(
            """{"broadcaster_id":"1","title":"Кто выиграет спор?","outcomes":[{"title":"Лена"},{"title":"Дима"}],"prediction_window":60}""",
            votes.bodies.value.single(),
        )
        voting.lock()
        live(VoteStatus.LOCKED)
        voting.finish("o1")
        val done = until { it.vote?.status == VoteStatus.RESOLVED }.vote!!
        assertEquals("Дима", done.winner?.title)
        assertEquals("""{"broadcaster_id":"1","id":"${vote.id}","status":"RESOLVED","winning_outcome_id":"o1"}""", votes.bodies.value.last())
        // итог показали — экран снова свободен
        assertNull(until { it.vote == null }.trouble)
    }

    @Test
    fun `отмена возвращает всем`() = test {
        votes.add("v1")
        open()
        live()
        voting.cancel()
        until { it.vote?.status == VoteStatus.CANCELED }
        assertEquals("CANCELED", votes.all.value.single().status)
        until { it.vote == null }
    }

    @Test
    fun `второе нажатие пока ждём ответа ничего не делает`() = test {
        open()
        votes.answerAllowed.value = false
        voting.open("Раз?", listOf("Да", "Нет"), 60)
        votes.bodies.first { it.size == 1 }
        voting.open("Два?", listOf("Да", "Нет"), 60)
        votes.answerAllowed.value = true
        assertEquals("Раз?", live().title)
        assertEquals(1, votes.bodies.value.size)
    }

    @Test
    fun `ответ на запуск потерялся а голосование идёт`() = test {
        open()
        votes.answerWith = HttpStatusCode.BadGateway
        voting.open("Дойду?", listOf("Да", "Нет"), 60)
        assertEquals("Дойду?", live().title)
        assertNull(voting.state.value.trouble)
    }

    @Test
    fun `ответ на победителя потерялся а баллы розданы`() = test {
        votes.add("v1", status = "LOCKED")
        open()
        live(VoteStatus.LOCKED)
        votes.answerWith = HttpStatusCode.BadGateway
        voting.finish("o0")
        assertEquals("Да", until { it.vote?.status == VoteStatus.RESOLVED }.vote?.winner?.title)
        assertNull(answered().trouble)
    }

    @Test
    fun `победителя уже выбрали на сайте — верим сайту`() = test {
        votes.add("v1", status = "LOCKED")
        open()
        live(VoteStatus.LOCKED)
        votes.change("v1") { copy(status = "RESOLVED", winner = "o1") }
        voting.finish("o0")
        assertEquals("Нет", until { it.vote?.status == VoteStatus.RESOLVED }.vote?.winner?.title)
        assertNull(answered().trouble)
    }

    @Test
    fun `нет сети — говорим и ничего не теряем`() = test {
        votes.add("v1", status = "LOCKED")
        open()
        live(VoteStatus.LOCKED)
        twitch.offline = true
        voting.finish("o0")
        val state = until { it.trouble != null }
        assertEquals(VoteTrouble.OFFLINE, state.trouble)
        assertEquals(VoteStatus.LOCKED, state.vote?.status)
        twitch.offline = false
        voting.finish("o0")
        until { it.vote?.status == VoteStatus.RESOLVED && it.trouble == null }
    }

    @Test
    fun `отказы называются по-своему`() = test {
        open()
        suspend fun refused(code: Int, message: String): VoteTrouble? {
            votes.refusal = HttpStatusCode.fromValue(code) to message
            voting.open("Дойду?", listOf("Да", "Нет"), 60)
            return until { !it.isBusy && it.trouble != null }.trouble.also { voting.forgetTrouble() }
        }
        assertEquals(VoteTrouble.NO_POINTS, refused(400, "The broadcaster must have Channel Points enabled."))
        assertEquals(VoteTrouble.NO_POINTS, refused(403, "channel points are only available to partners and affiliates"))
        assertEquals(VoteTrouble.REJECTED, refused(400, "The outcome's title failed AutoMod checks."))
        assertEquals(VoteTrouble.BAD, refused(400, "The outcome's title is too long."))
        assertNull(voting.state.value.vote)
    }

    @Test
    fun `уже идёт другое — показываем его`() = test {
        open()
        until { it.access == TwitchAccess.READY }
        votes.add("v1", title = "С сайта?")
        voting.open("Дойду?", listOf("Да", "Нет"), 60)
        until { it.vote?.title == "С сайта?" }
    }

    @Test
    fun `голосование с сайта видно от начала до конца`() = test {
        val line = open()
        val vote = votes.add("v1")
        line.send(FakeVotes.event("begin", vote))
        live()
        line.send(FakeVotes.event("progress", vote.copy(points = listOf(700, 5000))))
        assertEquals(listOf(700L, 5000L), until { it.vote?.options?.last()?.points == 5000L }.vote?.options?.map { it.points })
        votes.change("v1") { copy(status = "LOCKED") }
        line.send(FakeVotes.event("lock", vote))
        // в «приём окончен» ставок может быть меньше, чем уже видели
        assertEquals(5000L, live(VoteStatus.LOCKED).options.last().points)
        votes.change("v1") { copy(status = "CANCELED") }
        line.send(FakeVotes.event("end", vote.copy(status = "CANCELED")))
        until { it.vote?.status == VoteStatus.CANCELED }
    }

    @Test
    fun `опоздавшее событие не воскрешает законченное`() = test {
        val vote = votes.add("v1")
        val line = open()
        live()
        voting.cancel()
        until { it.vote?.status == VoteStatus.CANCELED }
        line.send(FakeVotes.event("progress", vote))
        until { it.vote == null }
        line.send(FakeVotes.event("progress", vote))
        line.send(FakeVotes.event("begin", votes.add("v2", title = "Новое?")))
        assertEquals("Новое?", live().title)
    }

    @Test
    fun `законченное до запуска не показываем`() = test {
        votes.add("v1", status = "RESOLVED")
        val line = open()
        line.send(FakeVotes.event("begin", votes.add("v2", title = "Новое?")))
        assertEquals("Новое?", until { it.vote != null }.vote?.title)
    }

    @Test
    fun `событие об окончании приёма потерялось — узнаём сами`() = test {
        votes.add("v1", startedAt = Clock.System.now() - 2.minutes)
        open()
        live()
        votes.change("v1") { copy(status = "LOCKED") }
        live(VoteStatus.LOCKED)
    }

    @Test
    fun `вход без нового права просит войти и к Twitch не ходит`() = test {
        votes.add("v1")
        secrets.logIn(scopes = setOf("user:read:chat", TwitchConfig.SCOPE_REDEMPTIONS))
        voting.start()
        until { it.access == TwitchAccess.NEEDS_LOGIN }
        voting.open("Дойду?", listOf("Да", "Нет"), 60)
        assertEquals(VoteTrouble.LOGIN, until { it.trouble != null }.trouble)
        delay(200)
        assertTrue(votes.bodies.value.isEmpty())
        assertTrue(twitch.asked.value.isEmpty())
    }

    @Test
    fun `нажали раньше чем включилось - отказ не пропадает`() = test {
        secrets.logIn(scopes = setOf("user:read:chat"))
        voting.open("Дойду?", listOf("Да", "Нет"), 60)
        until { it.trouble == VoteTrouble.LOGIN }
        voting.start()
        delay(300)
        assertEquals(VoteTrouble.LOGIN, voting.state.value.trouble)
    }

    @Test
    fun `вышли из аккаунта — голосования на экране нет`() = test {
        votes.add("v1")
        open()
        live()
        session.logout()
        assertEquals(VotingState(), until { it.access == TwitchAccess.LOGGED_OUT })
    }
}
