package n7.bondcast.chat.twitch

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Просьбы о наградах и заказах до настоящего HTTP: поддельный Twitch отвечает по правилам из описания. */
class RewardsApiTest {

    private val twitch = FakeTwitch()
    private val points = twitch.points
    private val secrets = MemorySecrets()
    private val session by lazy { twitchSession(twitch.http, secrets, "client") }
    private val eventSub by lazy { EventSubConnection(session, twitch.http, "client", twitch.url) }
    private val rewards by lazy { twitchRewards(session, eventSub, TwitchApi(twitch.http, "client")) }

    @AfterTest
    fun tearDown() {
        eventSub.close()
        twitch.close()
    }

    private fun test(scopes: Set<String> = setOf(TwitchConfig.SCOPE_REDEMPTIONS), block: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        secrets.logIn(scopes = scopes)
        twitch.scopes = scopes.toList()
        withTimeout(30_000, block)
    }

    private val requests get() = points.requests.value

    private fun <T> TwitchReply<T>.value(): T = assertIs<TwitchReply.Done<T>>(this).value

    private fun refused(why: RewardRefusal) = TwitchReply.Refused(why)

    @Test
    fun `новая награда закрывается не сразу и сразу видна в списке`() = test {
        rewards.reload()
        val made = rewards.create(RewardFields("Вжух", 300, enabled = false, prompt = "Звук", color = "#112233", input = false, cooldownSec = 60, maxPerStream = 0, maxPerUser = 2)).value()
        assertEquals(TwitchReward(made.id, "Вжух", 300, false, managed = true, prompt = "Звук", color = "#112233", cooldownSec = 60, maxPerUser = 2), made)
        assertEquals(listOf(made), rewards.rewards.value)
        assertEquals(
            """{"title":"Вжух","cost":300,"is_enabled":false,"prompt":"Звук","background_color":"#112233","is_user_input_required":false,""" +
                """"is_global_cooldown_enabled":true,"global_cooldown_seconds":60,"is_max_per_stream_enabled":false,""" +
                """"is_max_per_user_per_stream_enabled":true,"max_per_user_per_stream":2,"should_redemptions_skip_request_queue":false}""",
            points.bodies.value.last(),
        )
    }

    @Test
    fun `правка меняет только названное`() = test {
        points.add("r1", "Вжух")
        rewards.reload()
        val changed = rewards.change("r1", RewardFields(cost = 5, cooldownSec = 0)).value()
        assertEquals(TwitchReward("r1", "Вжух", 5, true, managed = true, color = "#00E5CB"), changed)
        assertEquals(listOf(changed), rewards.rewards.value)
        assertEquals("""{"cost":5,"is_global_cooldown_enabled":false,"should_redemptions_skip_request_queue":false}""", points.bodies.value.last())
    }

    @Test
    fun `отказы называются по-своему`() = test {
        points.add("r1", "Вжух")
        points.add("r2", "Чужая", isOurs = false)
        rewards.reload()
        assertEquals(refused(RewardRefusal.TITLE_TAKEN), rewards.create(RewardFields("вЖУХ", 1)))
        assertEquals(refused(RewardRefusal.NOT_OURS), rewards.change("r2", RewardFields(cost = 1)))
        assertEquals(refused(RewardRefusal.NOT_OURS), rewards.delete("r2"))
        assertEquals(refused(RewardRefusal.GONE), rewards.change("r9", RewardFields(cost = 1)))
        assertEquals(refused(RewardRefusal.GONE), rewards.delete("r9"))
        assertEquals(refused(RewardRefusal.GONE), rewards.openOrders("r9"))
        assertEquals(refused(RewardRefusal.NOT_OURS), rewards.finish("r2", listOf("o1"), refund = true))
    }

    @Test
    fun `слова отказа разбираем и фразой и заглавными`() = test {
        suspend fun answer(message: String): TwitchReply<*> {
            points.outage = HttpStatusCode.BadRequest to """{"error":"Bad Request","status":400,"message":"$message"}"""
            return rewards.create(RewardFields("Новая", 1)).also { points.outage = null }
        }
        assertEquals(refused(RewardRefusal.REJECTED), answer("AutoMod rejected the content in the title or prompt field."))
        assertEquals(refused(RewardRefusal.REJECTED), answer("CREATE_CUSTOM_REWARD_AUTOMOD_REJECTED"))
        assertEquals(refused(RewardRefusal.TITLE_TAKEN), answer("The title must be unique amongst all of the broadcaster's custom rewards."))
        assertEquals(refused(RewardRefusal.NO_ROOM), answer("The request exceeds the maximum number of rewards allowed per channel."))
        assertEquals(refused(RewardRefusal.BAD), answer("The title must contain a minimum of 1 character and a maximum of 45 characters."))
        assertEquals(refused(RewardRefusal.BAD), answer("что-то новое"))
    }

    @Test
    fun `незнакомые слова отказа объясняет сам список`() = test {
        points.add("r1", "Вжух")
        rewards.reload()
        // отказывают только на создание, список отдают
        val fields = RewardFields("ВЖУХ", 0)
        points.refuseCreate = "INVALID"
        assertEquals(refused(RewardRefusal.TITLE_TAKEN), rewards.create(fields))
        assertEquals(refused(RewardRefusal.BAD), rewards.create(fields.copy(title = "Другая")))
        repeat(49) { points.add("x$it", "Награда $it") }
        assertEquals(refused(RewardRefusal.NO_ROOM), rewards.create(fields.copy(title = "Другая")))
    }

    @Test
    fun `отвергнутый токен обновляется один раз`() = test {
        points.add("r1", "Вжух")
        twitch.tokenSuffix = "-new"
        points.rejectTokens = 1
        assertEquals(1, rewards.reload().value().size)
        assertEquals(1, twitch.tokenAsked.value)

        points.rejectTokens = 2
        assertEquals(refused(RewardRefusal.LOGIN), rewards.delete("r1"))
        assertEquals(0, points.rejectTokens)
        assertEquals(1, points.rewards.value.size)
    }

    @Test
    fun `сбой — это не отказ`() = test {
        points.add("r1", "Вжух")
        for (code in listOf(429, 500, 503)) {
            points.outage = HttpStatusCode.fromValue(code) to "{}"
            assertIs<TwitchReply.Failed>(rewards.finish("r1", listOf("o1"), refund = true), "$code")
            assertIs<TwitchReply.Failed>(rewards.reload(), "$code")
        }
        points.outage = null
        twitch.offline = true
        assertIs<TwitchReply.Failed>(rewards.delete("r1"))
    }

    @Test
    fun `без права к Twitch даже не идём`() = test(scopes = setOf("user:read:chat")) {
        assertEquals(refused(RewardRefusal.LOGIN), rewards.reload())
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `незакрытые заказы собираются со всех страниц`() = test {
        points.add("r1", "Вжух")
        points.orders.value = List(120) { FakePoints.Order("o$it", "r1") } + FakePoints.Order("done", "r1", "FULFILLED")
        val open = rewards.openOrders("r1").value()
        assertEquals(List(120) { "o$it" }, open.map { it.id })
        assertEquals("Привет o7", open[7].text)
        assertTrue(open.all { it.status == RedemptionStatus.OPEN && it.userName == "Лена" && it.cost == 100 })
    }

    @Test
    fun `в пачке выходит только у тех кто ещё открыт`() = test {
        points.add("r1", "Вжух")
        points.orders.value = listOf(FakePoints.Order("a", "r1"), FakePoints.Order("b", "r1", "FULFILLED"), FakePoints.Order("c", "r1"))
        assertEquals(setOf("a", "c"), rewards.finish("r1", listOf("a", "b", "c", "нет"), refund = true).value())
        assertEquals("""{"status":"CANCELED"}""", points.bodies.value.last())
        // открытых не осталось — это не сбой и не пропажа награды
        assertEquals(emptySet(), rewards.finish("r1", listOf("a"), refund = false).value())
        val now = rewards.redemptions("r1", listOf("a", "b", "нет")).value()
        assertEquals(mapOf("a" to RedemptionStatus.REFUNDED, "b" to RedemptionStatus.CLOSED), now.associate { it.id to it.status })
        assertEquals(emptyList(), rewards.redemptions("r1", listOf("нет")).value())
    }
}
