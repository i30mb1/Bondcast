package n7.bondcast.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import n7.bondcast.donations.DonationsLogin
import n7.bondcast.donations.DonationsState
import n7.bondcast.memes.MemeServer
import n7.bondcast.memes.ServerQuestion
import n7.bondcast.memes.ServerReply
import n7.bondcast.memes.ServerTalk
import n7.bondcast.settings.CardPlace
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Раздел «Донаты» веб-панели со стороны телефона. Как ведёт себя сама панель — server/stream/panel/donations-e2e.test.js. */
class DonationsPanelTest {

    private val lena = DonationItem(7, "Лена", "500 ₽", "Привет!", isVoice = false, atMs = 1_000, DonationStatus.SHOWN)

    private inner class FakeDesk : DonationDesk {
        override val state = MutableStateFlow(DonationDeskState(isAvailable = true, login = DonationsState.LIVE, recent = listOf(lena)))
        val done = ArrayList<String>()

        override fun start() = Unit
        override fun onScreen(on: Boolean) = Unit
        override fun replay(id: Long) {
            done += "replay $id"
            state.update { it.copy(playing = lena) }
        }

        override fun skip() {
            done += "skip"
            state.update { it.copy(playing = null) }
        }

        override fun stop() = Unit
        override suspend fun login(open: (url: String) -> Unit) = DonationsLogin.FAILED
        override fun logout() = Unit
    }

    /** Помнит снимок и повторяет команду, пока не узнает итог, как настоящая. */
    private class FakePanel : DonationsTalk {
        val asked = ArrayList<DonationsTold>()
        val snapshots = ArrayList<JsonObject>()
        val results = ArrayList<String>()
        val commands = MutableStateFlow<List<JsonObject>>(emptyList())
        var known: String? = null
        var isDown = false
        val isOpen = MutableStateFlow(true)
        private var saidOpen = false

        /** Итоги по дороге теряются. */
        var isDeaf = false

        fun command(text: String) = commands.update { it + Json.parseToJsonElement(text).jsonObject }

        override suspend fun tell(server: MemeServer, told: DonationsTold, withSnapshot: Boolean, results: List<JsonObject>): DonationsReply {
            asked += told
            if (isDown) return DonationsReply.Trouble("нет сети")
            if (withSnapshot) {
                snapshots += told.snapshot
                known = told.version
            }
            if (!isDeaf && results.isNotEmpty()) {
                this.results += results.map { it.toString() }
                commands.update { all -> all.filterNot { command -> results.any { it["id"] == command["id"] } } }
            }
            if (known == told.version) withTimeoutOrNull(HOLD_MS) { combine(commands, isOpen) { work, open -> work.isNotEmpty() || open && !saidOpen }.first { it } }
            saidOpen = isOpen.value
            return DonationsReply.Ready(known, isOpen.value, commands.value)
        }
    }

    private inner class World(val test: TestScope, val scope: CoroutineScope) {
        val settings = MutableStateFlow(StreamSettings(host = "203.0.113.7", telemetryPassword = "secret"))
        val desk = FakeDesk()
        val panel = FakePanel()
        val air = MutableStateFlow(false)
        val phone = DonationsPanelImpl(
            scope, desk, settings,
            save = { enabled, voice, volume, place ->
                settings.update { it.copy(donationsEnabled = enabled ?: it.donationsEnabled, donationsVoice = voice ?: it.donationsVoice, memesVolume = volume ?: it.memesVolume, cardPlace = place ?: it.cardPlace) }
            },
            panel, air, device = "d".repeat(32), time = test.testScheduler.timeSource,
        )

        fun after(ms: Long) = with(test) {
            advanceTimeBy(ms)
            runCurrent()
        }
    }

    private fun world(block: World.() -> Unit) = runTest {
        val world = World(this, ownScope())
        world.phone.start()
        try {
            world.block()
        } finally {
            world.scope.cancel()
        }
    }

    @Test
    fun `рассказывает на экране или в эфире и только своему серверу`() = world {
        after(MINUTE)
        assertEquals(0, panel.asked.size)
        phone.onScreen(true)
        after(SECOND)
        assertEquals(1, panel.snapshots.size)
        // новое окно открылось раньше, чем закрылось прежнее
        phone.onScreen(true)
        phone.onScreen(false)
        after(MINUTE)
        val open = panel.asked.size
        after(MINUTE)
        assertTrue(panel.asked.size > open)
        phone.onScreen(false)
        after(SECOND)
        val quiet = panel.asked.size
        after(10 * MINUTE)
        assertEquals(quiet, panel.asked.size)
        air.value = true
        after(SECOND)
        assertTrue(panel.asked.last().air)
        settings.update { it.copy(telemetryPassword = "") }
        after(SECOND)
        val last = panel.asked.size
        after(10 * MINUTE)
        assertEquals(last, panel.asked.size)
    }

    @Test
    fun `донатов в сборке нет — молчит`() = runTest {
        val scope = ownScope()
        val world = World(this, scope)
        world.desk.state.value = DonationDeskState()
        world.phone.start()
        world.phone.onScreen(true)
        world.after(MINUTE)
        assertEquals(0, world.panel.asked.size)
        scope.cancel()
    }

    @Test
    fun `снимок уходит только когда изменился`() = world {
        phone.onScreen(true)
        after(5 * MINUTE)
        assertEquals(1, panel.snapshots.size)
        // донат пришёл и заиграл — это один рассказ
        val next = lena.copy(id = 8, status = DonationStatus.WAITING)
        desk.state.update { it.copy(recent = listOf(next, lena)) }
        after(100)
        desk.state.update { it.copy(recent = listOf(next.copy(status = DonationStatus.PLAYING), lena)) }
        after(SECOND)
        assertEquals(2, panel.snapshots.size)
        // панель запустили заново
        panel.known = null
        after(MINUTE)
        assertEquals(3, panel.snapshots.size)
    }

    @Test
    fun `в эфире без открытого раздела снимок не спешит а открыли — уходит сразу`() = world {
        panel.isOpen.value = false
        air.value = true
        after(SECOND)
        assertEquals(1, panel.snapshots.size)
        fun arrives(id: Long) = desk.state.update { it.copy(recent = listOf(lena.copy(id = id)) + it.recent) }
        repeat(3) {
            arrives(10L + it)
            after(2 * SECOND)
        }
        assertEquals(1, panel.snapshots.size)
        after(15 * SECOND)
        assertEquals(2, panel.snapshots.size)

        arrives(20)
        after(SECOND)
        panel.isOpen.value = true
        after(SECOND)
        assertEquals(3, panel.snapshots.size)
        arrives(21)
        after(SECOND)
        assertEquals(4, panel.snapshots.size)
    }

    @Test
    fun `панель молчит — снимок ей не шлём и спрашиваем всё реже`() = world {
        panel.isDown = true
        phone.onScreen(true)
        after(10 * MINUTE)
        assertTrue(panel.asked.size in 5..20, "${panel.asked.size}")
        assertEquals(0, panel.snapshots.size)
        panel.isDown = false
        after(2 * MINUTE)
        assertEquals(1, panel.snapshots.size)
    }

    @Test
    fun `повторить и пропустить`() = world {
        phone.onScreen(true)
        after(SECOND)
        panel.command("""{"id":"a","do":"replay","donation":7}""")
        after(SECOND)
        // играет уже другой: опоздавший пропуск его не оборвёт
        panel.command("""{"id":"b","do":"skip","donation":5}""")
        after(SECOND)
        assertEquals(listOf("replay 7"), desk.done)
        panel.command("""{"id":"c","do":"skip","donation":7}""")
        after(SECOND)
        assertEquals(listOf("replay 7", "skip"), desk.done)
        panel.command("""{"id":"d","do":"replay","donation":99}""")
        panel.command("""{"id":"e","do":"незнакомое"}""")
        after(SECOND)
        assertEquals(
            listOf("""{"id":"a","ok":true}""", """{"id":"b","ok":true}""", """{"id":"c","ok":true}""", """{"id":"d","ok":false,"code":"gone"}""", """{"id":"e","ok":false,"code":"bad"}"""),
            panel.results,
        )
    }

    @Test
    fun `итог потерялся — второй раз не играет`() = world {
        phone.onScreen(true)
        after(SECOND)
        panel.isDeaf = true
        panel.command("""{"id":"a","do":"replay","donation":7}""")
        after(5 * SECOND)
        panel.isDeaf = false
        after(SECOND)
        assertEquals(listOf("replay 7"), desk.done)
        assertEquals(listOf("""{"id":"a","ok":true}"""), panel.results)
    }

    @Test
    fun `настройки меняются и возвращаются в снимке`() = world {
        phone.onScreen(true)
        after(SECOND)
        panel.command("""{"id":"a","do":"set","volume":40,"voice":false}""")
        after(SECOND)
        assertEquals(listOf(true, false, 0.4f), settings.value.run { listOf(donationsEnabled, donationsVoice, memesVolume) })
        val told = panel.snapshots.last()
        assertEquals(listOf("true", "false", "40"), listOf("enabled", "voice", "volume").map { told[it].toString() })
    }

    @Test
    fun `место карточки меняется и возвращается в снимке`() = world {
        phone.onScreen(true)
        after(SECOND)
        panel.command("""{"id":"a","do":"set","place":{"x":0.25,"y":-3}}""")
        after(SECOND)
        assertEquals(CardPlace(0.25f, 0f), settings.value.cardPlace)
        assertEquals("""{"x":0.25,"y":0.0}""", panel.snapshots.last()["place"].toString())
        assertEquals(listOf("""{"id":"a","ok":true}"""), panel.results)
    }

    @Test
    fun `непонятное место ничего не меняет`() = world {
        phone.onScreen(true)
        after(SECOND)
        val before = settings.value
        val places = listOf("null", "7", "[]", "{}", """{"x":0.5}""", """{"x":0.5,"y":"низ"}""", """{"x":0.5,"y":null}""", """{"x":0.5,"y":"NaN"}""")
        for ((index, place) in places.withIndex()) {
            panel.command("""{"id":"$index","do":"set","volume":10,"place":$place}""")
            after(SECOND)
        }
        assertEquals(before, settings.value)
        assertEquals(places.indices.map { """{"id":"$it","ok":false,"code":"bad"}""" }, panel.results)
    }

    @Test
    fun `рассказ такой какой примет сервер`() {
        val long = lena.copy(name = "я".repeat(300), amount = "1".repeat(300), text = "т".repeat(600))
        val state = DonationDeskState(login = DonationsState.NEEDS_LOGIN, recent = listOf(lena) + List(120) { long.copy(id = 100L + it) })
        val donations = DonationsJson.snapshot(state, StreamSettings())["donations"] as List<*>
        assertEquals(100, donations.size)
        assertEquals("""{"id":100,"name":"${"я".repeat(100)}","amount":"${"1".repeat(60)}","text":"${"т".repeat(400)}","isVoice":false,"at":1000,"state":"shown"}""", donations[1].toString())

        val told = DonationsTold("d".repeat(32), air = false, DonationsJson.snapshot(state.copy(recent = listOf(lena)), StreamSettings()))
        val snapshot = """{"login":"login","enabled":true,"voice":true,"volume":100,"place":{"x":0.5,"y":0.9},"donations":[{"id":7,"name":"Лена","amount":"500 ₽","text":"Привет!","isVoice":false,"at":1000,"state":"shown"}]}"""
        fun written(snapshot: String) = """{"nonce":"N","device":"${"d".repeat(32)}","air":false,"version":"${told.version}","snapshot":$snapshot,"results":[]}"""
        assertEquals(written(snapshot), DonationsJson.write("N", told, withSnapshot = true, emptyList()).toString())
        assertEquals(written("null"), DonationsJson.write("N", told, withSnapshot = false, emptyList()).toString())
        assertTrue(Regex("[0-9a-f]{32}").matches(told.version))
    }

    @Test
    fun `вопрос и ответ`() = runTest {
        var reply: ServerReply = ServerReply.Own("""{"state":"ready","known":null,"isOpen":true,"commands":[{"id":"1"}],"новое":1}""".encodeToByteArray())
        val asked = ArrayList<ServerQuestion>()
        val talk = DonationsTalkImpl(object : ServerTalk {
            override suspend fun ask(server: MemeServer, question: ServerQuestion): ServerReply {
                asked += question
                return reply
            }
        })
        suspend fun tell() = talk.tell(
            MemeServer(TelemetryAddress("203.0.113.7", 5001), "secret"),
            DonationsTold("d", air = false, DonationsJson.snapshot(DonationDeskState(), StreamSettings())), withSnapshot = false, emptyList(),
        )

        val ready = assertIs<DonationsReply.Ready>(tell())
        assertEquals(listOf("/v1/donations", "donations", "v1-donations"), asked.single().run { listOf(path, session, stamp) })
        assertEquals(listOf(null, true, 1), listOf(ready.known, ready.isOpen, ready.commands.size))
        for (bad in listOf("""{"state":"panel"}""", "не json")) {
            reply = ServerReply.Own(bad.encodeToByteArray())
            assertIs<DonationsReply.Trouble>(tell(), bad)
        }
        reply = ServerReply.Refused(404)
        assertEquals(DonationsReply.Trouble("код 404"), tell())
    }

    private companion object {
        const val SECOND = 1_000L
        const val MINUTE = 60_000L
        const val HOLD_MS = 25_000L
    }
}
