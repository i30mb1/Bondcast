package n7.bondcast.rewards

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import n7.bondcast.chat.twitch.TwitchAccess
import n7.bondcast.chat.twitch.TwitchChannel
import n7.bondcast.chat.twitch.TwitchReward
import n7.bondcast.memes.AirState
import n7.bondcast.memes.LibraryFailure
import n7.bondcast.memes.LibraryState
import n7.bondcast.memes.MemeFate
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.MemesState
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.MemePlace
import n7.bondcast.settings.TelemetryAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PanelLinkTest {

    @Test
    fun `спрашивает пока на экране или в эфире`() = world {
        val phone = phone().launch()
        after(60 * SECOND)
        assertTrue(panel.told.size in 2..5, "${panel.told.size}")
        // новое окно открылось раньше, чем закрылось прежнее
        phone.desk.onScreen(true)
        phone.desk.onScreen(false)
        after(MINUTE)
        val open = panel.told.size
        after(MINUTE)
        assertTrue(panel.told.size > open)
        phone.desk.onScreen(false)
        after(SECOND)
        val quiet = panel.told.size
        after(10 * MINUTE)
        assertEquals(quiet, panel.told.size)
        phone.desk.air(AirState.LIVE)
        after(SECOND)
        assertEquals(true, panel.told.last().air)
        assertTrue(panel.told.size > quiet)
    }

    @Test
    fun `на панели новый мем — забираем не дожидаясь пока приложение откроют`() = world {
        val phone = phone().launch()
        after(MINUTE)
        assertEquals(0, phone.memes.refreshes)
        panel.library = null
        after(MINUTE)
        panel.library = "2"
        after(3 * MINUTE)
        assertEquals(1, phone.memes.refreshes)
    }

    @Test
    fun `кого читать вслух панель говорит и в эфире`() = world {
        val phone = phone().launch(AirState.LIVE)
        after(MINUTE)
        assertEquals(null, phone.memes.spoken)
        panel.speak = setOf("ours")
        after(MINUTE)
        assertEquals(setOf("ours"), phone.memes.spoken)
    }

    @Test
    fun `мемы не забрались при открытии — забираем как только панель ответила`() = world {
        panel.isDown = true
        val phone = phone().launch()
        phone.memes.state.value = MemesState(library = LibraryState.Failed(LibraryFailure.NO_ANSWER))
        after(MINUTE)
        assertEquals(0, phone.memes.refreshes)
        panel.isDown = false
        after(2 * MINUTE)
        assertEquals(1, phone.memes.refreshes)
    }

    @Test
    fun `новость рассказывает не дожидаясь ответа`() = world {
        phone().launch()
        after(30 * SECOND)
        val before = panel.told.size
        repeat(5) { twitch.order("o$it") }
        after(2 * SECOND)
        assertEquals(before + 1, panel.told.size)
        assertEquals(5, panel.told.last().orders.size)
    }

    @Test
    fun `место мемов сменили — панель узнаёт сама и один раз`() = world {
        val phone = phone().launch()
        after(30 * SECOND)
        assertEquals(MemePlace(), panel.told.last().place)
        val before = panel.told.size
        val corner = MemePlace(1f, 1f, 0.3f)
        // двигали трижды подряд, следом сменили другую настройку
        phone.settings.update { it.copy(memesPlace = MemePlace(0f, 0f, 0.3f)) }
        phone.settings.update { it.copy(memesPlace = MemePlace(1f, 0f, 0.3f)) }
        after(300)
        phone.settings.update { it.copy(memesPlace = corner) }
        after(2 * SECOND)
        assertEquals(before + 1, panel.told.size)
        assertEquals(corner, panel.told.last().place)
        phone.settings.update { it.copy(memesVolume = 0.2f) }
        after(3 * SECOND)
        assertEquals(before + 1, panel.told.size)
    }

    @Test
    fun `панель молчит — паузы растут до минуты`() = world {
        val asked = ArrayList<Long>()
        val dead = object : PanelTalk {
            override suspend fun tell(server: MemeServer, told: Told, results: List<JsonObject>): PanelReply {
                asked += test.testScheduler.currentTime / SECOND
                return PanelReply.Trouble("нет сети")
            }
        }
        phone(panel = dead).launch()
        after(200 * SECOND)
        assertEquals(listOf(2L, 4, 8, 16, 32, 60, 60), asked.zipWithNext { a, b -> b - a }.take(7).let { it + List(7 - it.size) { 60L } })
    }

    @Test
    fun `заказы сыплются без конца — ответ панели всё равно доходит`() = world {
        val home = phone("дом").launch { listOf(MemeFate.NO_AIR) }
        after(30 * SECOND)
        repeat(400) {
            twitch.order("o$it")
            after(SECOND)
        }
        assertTrue(twitch.refunded.isNotEmpty())
        assertEquals(30, home.desk.state.value.recent.size)
        assertEquals(100, panel.told.last().orders.size)
    }

    private val told = Told(
        device = "d".repeat(32),
        air = false,
        access = TwitchAccess.NEEDS_LOGIN,
        channel = TwitchChannel("1", "kanal"),
        rewards = listOf(TwitchReward("r", "Т".repeat(300), 10, enabled = true, color = "красный", image = "http://evil/x.png")),
        orders = listOf(
            Order("ok", "1", "r", "Вжух", "Вася", 10, START, START, managed = null, isMeme = true),
            Order("с пробелом", "1", "r", "Вжух", "Вася", 10, START, START, managed = true, isMeme = true),
        ),
        place = MemePlace(0.5f, 0.25f, 0.45f),
    )

    @Test
    fun `рассказ такой какой примет сервер`() {
        assertEquals(
            """{"nonce":"N","device":"${"d".repeat(32)}","air":false,"access":"login","place":{"x":0.5,"y":0.25,"size":0.45},"channel":{"id":"1","login":"kanal"},""" +
                """"rewards":[{"id":"r","title":"${"Т".repeat(200)}","cost":10,"enabled":true,"managed":false,"prompt":"","color":"#9147FF",""" +
                """"input":false,"paused":false,"cooldownSec":0,"maxPerStream":0,"maxPerUser":0,"image":null}],""" +
                """"orders":[{"id":"ok","rewardId":"r","title":"Вжух","user":"Вася","cost":10,"at":$START,"state":"waiting","auto":false,"managed":false}],""" +
                """"results":[]}""",
            PanelJson.write("N", told, emptyList()).toString(),
        )
        // не число сломало бы весь рассказ
        assertTrue("place" !in PanelJson.write("N", told.copy(place = MemePlace(x = Float.NaN)), emptyList()))
    }

    @Test
    fun `вопрос и ответ`() = runTest {
        var reply: ServerReply = ServerReply.Own("""{"state":"ready","commands":[{"id":"1"}],"bound":["r"],"played":["o"]}""".encodeToByteArray())
        val asked = ArrayList<ServerQuestion>()
        val talk = PanelTalkImpl(object : ServerTalk {
            override suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply {
                asked += question
                return reply
            }
        })
        suspend fun tell() = talk.tell(MemeServer(TelemetryAddress("203.0.113.7", 5001), "secret"), told, emptyList())

        val ready = assertIs<PanelReply.Ready>(tell())
        assertEquals(listOf("/v1/rewards", "rewards", "v1-rewards"), asked.first().run { listOf(path, session, stamp) })
        assertEquals(setOf("r"), ready.bound)
        assertEquals(setOf("o"), ready.played)
        assertEquals(1, ready.commands.size)
        assertEquals(null, ready.speak)
        reply = ServerReply.Own("""{"state":"ready","commands":[],"bound":["r"],"played":[],"speak":["r"]}""".encodeToByteArray())
        assertEquals(setOf("r"), assertIs<PanelReply.Ready>(tell()).speak)
        for (bad in listOf("""{"state":"panel"}""", "не json", """{"state":"ready","commands":[]}""")) {
            reply = ServerReply.Own(bad.encodeToByteArray())
            assertIs<PanelReply.Trouble>(tell(), bad)
        }
        reply = ServerReply.Refused(409)
        assertEquals(PanelReply.Trouble("код 409"), tell())
    }
}
