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
import kotlinx.serialization.json.JsonPrimitive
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

    /** Обрыв без прощания iPhone иногда замечает только по ping: 15 с до него и 30 с ожидания ответа. */
    private fun test(block: suspend CoroutineScope.() -> Unit): Unit = runBlocking { withTimeout(90_000, block) }

    private suspend fun open(): FakeTwitch.Connection {
        secrets.logIn(scopes = GRANTED)
        rewards.start()
        return twitch.connections.receive().also { twitch.awaitSubscribed(it, count = 4) }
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
                cost = 100,
                text = "Привет, \"друзья\"!",
            ),
            got,
        )
        assertEquals(
            listOf(FakeTwitch.REDEMPTION) + listOf("add", "update", "remove").map { "channel.channel_points_custom_reward.$it" },
            twitch.asked.value.map { it.second },
        )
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
        val image = parseObject("""{"url_1x":"https://a/1","url_2x":"https://a/2","url_4x":"https://a/4"}""")
        twitch.points.add("r1", "Вжух")
        twitch.points.add("r2", "Бум", isOurs = false, "is_enabled" to JsonPrimitive(false), "image" to image)
        open()
        assertEquals(
            listOf(
                TwitchReward("r1", "Вжух", 100, true, managed = true, color = "#00E5CB"),
                TwitchReward("r2", "Бум", 100, false, managed = false, color = "#00E5CB", image = "https://a/4"),
            ),
            rewards.rewards.first { it != null },
        )
        twitch.points.rewards.value = emptyList()
        rewards.refresh()
        rewards.rewards.first { it?.isEmpty() == true }
    }

    @Test
    fun `у канала нет баллов — список неизвестен а не пуст`() = test {
        twitch.points.outage = HttpStatusCode.Forbidden to """{"status":403,"message":"The broadcaster is not a partner or affiliate"}"""
        open()
        delay(500)
        assertNull(rewards.rewards.value)
    }

    @Test
    fun `сбой списка повторяется сам`() = test {
        twitch.points.outage = HttpStatusCode.ServiceUnavailable to "{}"
        open()
        delay(300)
        twitch.points.outage = null
        rewards.rewards.first { it?.isEmpty() == true }
    }

    @Test
    fun `события о наградах правят список без лишних вопросов`() = test {
        twitch.points.add("r1", "Вжух")
        twitch.points.add("r2", "Бум", isOurs = false)
        val line = open()
        rewards.rewards.first { it?.size == 2 }
        val asked = twitch.points.requests.value.size

        line.send(FakeTwitch.rewardChanged("update", "r1", "Вжух 2", 300))
        val changed = rewards.rewards.first { all -> all?.first()?.title == "Вжух 2" }!!.first()
        assertEquals(TwitchReward("r1", "Вжух 2", 300, true, managed = true, color = "#FA1ED2", cooldownSec = 30, maxPerStream = 7), changed)
        line.send(FakeTwitch.rewardChanged("remove", "r2", "Бум"))
        rewards.rewards.first { it?.size == 1 }
        assertEquals(asked, twitch.points.requests.value.size)

        // своя ли новая награда, знает только Helix
        twitch.points.add("r3", "Гонг")
        line.send(FakeTwitch.rewardChanged("add", "r3", "Гонг"))
        assertTrue(rewards.rewards.first { all -> all?.any { it.id == "r3" } == true }!!.single { it.id == "r3" }.managed)
    }

    @Test
    fun `отказ в подписках на награды не мешает заказам`() = test {
        twitch.refusal = { type -> HttpStatusCode.Forbidden.takeIf { type != FakeTwitch.REDEMPTION } }
        secrets.logIn(scopes = GRANTED)
        rewards.start()
        val line = twitch.connections.receive()
        twitch.asked.first { it.size == 4 }
        rewards.connections.first { it == 1 }
        val order = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.first() }
        line.send(FakeTwitch.redemption("o1"))
        assertEquals("o1", order.await().id)
    }

    @Test
    fun `отказ в подписке до переподключения не повторяется`() = test {
        twitch.refusal = { HttpStatusCode.Forbidden }
        secrets.logIn(scopes = GRANTED)
        rewards.start()
        val first = twitch.connections.receive()
        twitch.asked.first { it.size == 4 }
        delay(2_000)
        assertEquals(4, twitch.asked.value.size)
        twitch.refusal = { null }
        first.drop()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 4)
    }

    @Test
    fun `после обрыва подписка создаётся заново`() = test {
        open().drop()
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line, count = 4)
        val order = async(start = CoroutineStart.UNDISPATCHED) { rewards.orders.first() }
        line.send(FakeTwitch.redemption("o3"))
        assertEquals("o3", order.await().id)
        rewards.connections.first { it == 2 }
    }

    @Test
    fun `у прежнего входа права нет — подписки нет пока не войдут снова`() = test {
        secrets.logIn(scopes = setOf("user:read:chat"))
        rewards.start()
        delay(500)
        assertEquals(TwitchAccess.NEEDS_LOGIN, rewards.access.value)
        assertEquals(0, twitch.opened.value)

        twitch.scopes = GRANTED.toList()
        session.startDeviceLogin()
        rewards.access.first { it == TwitchAccess.READY }
        val line = twitch.connections.receive()
        twitch.awaitSubscribed(line, count = 4)
        // у того же аккаунта прежний токен не отзываем
        assertTrue(twitch.revoked.value.isEmpty())
    }

    @Test
    fun `вышли из аккаунта — подписки и списка больше нет а после входа всё возвращается`() = test {
        val line = open()
        session.logout()
        line.gone.first { it }
        rewards.access.first { it == TwitchAccess.LOGGED_OUT }
        rewards.rewards.first { it == null }
        twitch.revoked.first { it == listOf(FakeTwitch.TOKEN + FakeTwitch.SELF) }

        twitch.scopes = GRANTED.toList()
        session.startDeviceLogin()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 4)
        rewards.rewards.first { it != null }
    }

    @Test
    fun `награды и чат живут в одном соединении`() = test {
        secrets.logIn(scopes = GRANTED)
        repeat(50) { launch(Dispatchers.Default) { eventSub.start() } }
        rewards.start()
        twitch.awaitSubscribed(twitch.connections.receive(), count = 4)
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
