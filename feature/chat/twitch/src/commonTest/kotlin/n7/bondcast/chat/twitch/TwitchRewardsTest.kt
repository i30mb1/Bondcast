package n7.bondcast.chat.twitch

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Награды без чата: поддельный Twitch → EventSubConnection → TwitchRewards. */
class TwitchRewardsTest {

    private val twitch = FakeTwitch()
    private val secrets = MemorySecrets()
    private val session by lazy { twitchSession(twitch.http, secrets, "client") }
    private val eventSub by lazy { EventSubConnection(session, twitch.http, "client", twitch.url) }
    private val rewards by lazy { twitchRewards(session, eventSub, TwitchApi(twitch.http, "client")) }

    @AfterTest
    fun tearDown() {
        eventSub.close()
        twitch.close()
    }

    private fun test(block: suspend CoroutineScope.() -> Unit): Unit = runBlocking { withTimeout(30_000, block) }

    private suspend fun open(): FakeTwitch.Connection {
        secrets.logIn(scopes = GRANTED)
        rewards.start()
        return twitch.connections.receive().also { twitch.awaitSubscribed(it, count = 1) }
    }

    @Test
    fun `заказ доходит без чата со всеми полями`() = test {
        val line = open()
        val order = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.first() }
        line.send(FakeTwitch.redemption("o1"))
        val got = order.await()
        assertEquals(
            TwitchRewardOrder(
                id = "o1",
                rewardId = "r1",
                rewardTitle = "Вжух",
                userName = "Лена",
                redeemedAtMs = Instant.parse("2026-12-24T10:15:28.500Z").toEpochMilliseconds(),
                sentAtMs = Instant.parse("2026-12-24T10:15:30.123Z").toEpochMilliseconds(),
                receivedAtMs = got.receivedAtMs,
            ),
            got,
        )
        assertEquals(listOf(FakeTwitch.REDEMPTION), twitch.asked.value.map { it.second })
    }

    @Test
    fun `битый заказ не мешает следующему`() = test {
        val line = open()
        val order = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.first() }
        line.send(FakeTwitch.event(FakeTwitch.REDEMPTION, """"user_name":"x""""))
        line.send(FakeTwitch.redemption("o2"))
        assertEquals("o2", order.await().id)
    }

    @Test
    fun `список наград приходит и обновляется по просьбе`() = test {
        twitch.rewards = HttpStatusCode.OK to
            """{"data":[{"id":"r1","title":"Вжух","cost":100,"is_enabled":true},{"id":"r2","title":"Бум","cost":50,"is_enabled":false}]}"""
        open()
        assertEquals(listOf(TwitchReward("r1", "Вжух", 100, true), TwitchReward("r2", "Бум", 50, false)), rewards.rewards.first { it != null })
        twitch.rewards = HttpStatusCode.OK to """{"data":[]}"""
        rewards.refresh()
        rewards.rewards.first { it?.isEmpty() == true }
    }

    @Test
    fun `у канала нет баллов — список неизвестен а не пуст`() = test {
        twitch.rewards = HttpStatusCode.Forbidden to """{"status":403,"message":"must be affiliate"}"""
        open()
        delay(500)
        assertNull(rewards.rewards.value)
    }

    @Test
    fun `сбой списка повторяется сам`() = test {
        twitch.rewards = HttpStatusCode.ServiceUnavailable to "{}"
        open()
        delay(300)
        twitch.rewards = HttpStatusCode.OK to """{"data":[]}"""
        rewards.rewards.first { it?.isEmpty() == true }
    }

    @Test
    fun `отказ в подписке до переподключения не повторяется`() = test {
        twitch.refusal = { HttpStatusCode.Forbidden }
        secrets.logIn(scopes = GRANTED)
        rewards.start()
        val first = twitch.connections.receive()
        twitch.asked.first { it.size == 1 }
        delay(2_000)
        assertEquals(1, twitch.asked.value.size)
        twitch.refusal = { null }
        first.drop()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 1)
    }

    @Test
    fun `после обрыва подписка создаётся заново`() = test {
        open().drop()
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line, count = 1)
        val order = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.first() }
        line.send(FakeTwitch.redemption("o3"))
        assertEquals("o3", order.await().id)
    }

    @Test
    fun `у прежнего входа права нет — подписки нет пока не войдут снова`() = test {
        secrets.logIn(scopes = setOf("user:read:chat"))
        rewards.start()
        delay(500)
        assertEquals(RewardsAccess.NEEDS_LOGIN, rewards.access.value)
        assertEquals(0, twitch.opened.value)

        twitch.scopes = GRANTED.toList()
        session.startDeviceLogin()
        rewards.access.first { it == RewardsAccess.READY }
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line, count = 1)
        // у того же аккаунта прежний токен не отзываем
        assertTrue(twitch.revoked.value.isEmpty())
    }

    @Test
    fun `вышли из аккаунта — подписки и списка больше нет а после входа всё возвращается`() = test {
        val line = open()
        session.logout()
        line.gone.first { it }
        rewards.access.first { it == RewardsAccess.LOGGED_OUT }
        rewards.rewards.first { it == null }
        twitch.revoked.first { it == listOf(FakeTwitch.TOKEN + FakeTwitch.SELF) }

        twitch.scopes = GRANTED.toList()
        session.startDeviceLogin()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 1)
        rewards.rewards.first { it != null }
    }

    @Test
    fun `награды и чат живут в одном соединении`() = test {
        secrets.logIn(scopes = GRANTED)
        repeat(50) { launch(Dispatchers.Default) { eventSub.start() } }
        rewards.start()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 1)
        delay(500)
        assertEquals(1, twitch.opened.value)
    }

    @Test
    fun `несколько заказов подряд приходят по порядку`() = test {
        val line = open()
        val orders = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.take(20).toList() }
        repeat(20) { line.send(FakeTwitch.redemption("o$it")) }
        assertEquals(List(20) { "o$it" }, orders.await().map { it.id })
    }

    private companion object {
        val GRANTED = setOf("user:read:chat", TwitchConfig.SCOPE_REDEMPTIONS)
    }
}
