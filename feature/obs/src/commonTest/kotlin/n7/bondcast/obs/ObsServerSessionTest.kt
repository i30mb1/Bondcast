package n7.bondcast.obs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.StreamSettings
import n7.bondcast.settings.TelemetryAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ObsServerSessionTest {

    private var settings = StreamSettings(
        host = OUTSIDE,
        bondingEnabled = true,
        srtlaHost = OUTSIDE,
        homeHost = HOME,
        telemetryPassword = "k7m2pqrs",
    )
    private var home: String? = null
    private val failed = mutableListOf<String?>()
    private val route = object : HomeRoute {
        override suspend fun hostFor(server: HomeServer) = home
        override fun failed(host: String?) {
            failed += host
        }

        override fun forget() = Unit
    }

    private class Asked(val address: TelemetryAddress, val command: ObsCommand, val ticket: String)

    private val asked = mutableListOf<Asked>()
    private var streaming = false
    private var bytes = 0L
    private var reply: suspend (ObsCommand) -> ObsReply = { ready() }
    private var scene = "Игра"
    private val phases = mutableListOf<ObsPhase>()
    private var picture: ObsPicture? = null
    private val notices = mutableListOf<ObsNotice?>()

    private fun ready(extra: String = "") = ObsReply.Seen(
        parseObject(
            """{"state":"ready","ticket":"t${asked.size}"$extra,"scenes":["Игра","Перерыв"],"scene":"$scene","stream":{"on":$streaming,"time":"00:00:05.1","bytes":$bytes},
            "record":{"on":false},"stats":{"cpu":1.5,"fps":60,"lagged":0,"rendered":10,"dropped":0,"sent":10}}""",
        ),
    )

    private fun says(state: String) = ObsReply.Seen(parseObject("""{"state":"$state","ticket":"t"}"""))

    private fun TestScope.session() = ObsServerSession(
        { address, _, command, ticket ->
            asked += Asked(address, command, ticket)
            reply(command)
        },
        route,
        { settings },
        { phase, seen ->
            phases += phase
            picture = seen
        },
        { notices += it },
        testTimeSource,
    ).also { backgroundScope.launch { it.run() } }

    private fun TestScope.pass(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test
    fun `сцены видны сразу и без единой настройки пульта`() = runTest {
        session()
        pass(0)
        assertEquals(ObsPhase.Connected, phases.last())
        assertEquals(listOf("Игра", "Перерыв"), picture?.scenes)
        assertEquals("Игра", picture?.scene)
        assertEquals(TelemetryAddress(OUTSIDE, 5000), asked.single().address)
    }

    @Test
    fun `команда уходит не дожидаясь опроса и с билетом из последнего ответа`() = runTest {
        val session = session()
        pass(100)
        session.send(ObsCommand.Stream(on = true))
        pass(0)
        assertEquals(listOf(ObsCommand.Look, ObsCommand.Stream(on = true)), asked.map { it.command })
        assertEquals("t1", asked.last().ticket)
    }

    @Test
    fun `билет устарел и команда повторяется один раз с новым`() = runTest {
        val session = session()
        pass(100)
        reply = { if (asked.size == 2) ready(""","stale":true""") else ready() }
        session.send(ObsCommand.Scene("Перерыв"))
        pass(0)
        assertEquals(listOf("", "t1", "t2"), asked.map { it.ticket })
        reply = { ready(""","stale":true""") }
        session.send(ObsCommand.Scene("Перерыв"))
        pass(0)
        assertEquals(5, asked.size)
    }

    @Test
    fun `потерянная в дороге команда повторяется пока не дойдёт`() = runTest {
        val session = session()
        pass(100)
        reply = { if (asked.size < 4) ObsReply.Silent("тест") else ready() }
        session.send(ObsCommand.Stream(on = false))
        pass(5_000)
        assertEquals(3, asked.count { it.command == ObsCommand.Stream(on = false) })
        assertEquals(listOf(ObsNotice.WORKING, null), notices)
    }

    @Test
    fun `команда так и не дошла и человек об этом знает`() = runTest {
        val session = session()
        pass(100)
        reply = { ObsReply.Silent("тест") }
        session.send(ObsCommand.Stream(on = false))
        pass(20_000)
        assertEquals(listOf<ObsNotice?>(ObsNotice.WORKING, ObsNotice.LOST), notices)
        // и позже сама не выстрелит
        val sent = asked.count { it.command != ObsCommand.Look }
        reply = { ready() }
        pass(20_000)
        assertEquals(sent, asked.count { it.command != ObsCommand.Look })
    }

    @Test
    fun `OBS не послушался и об этом сказано`() = runTest {
        val session = session()
        pass(100)
        reply = { ready(""","failed":true""") }
        session.send(ObsCommand.Stream(on = true))
        pass(0)
        assertEquals(ObsNotice.NOT_DONE, notices.last())
    }

    @Test
    fun `потерялся только ответ и совет нажать ещё раз пропадает сам`() = runTest {
        val session = session()
        pass(100)
        reply = { ObsReply.Silent("тест") }
        session.send(ObsCommand.Stream(on = true))
        pass(20_000)
        reply = { ready() }
        pass(5_000)
        assertEquals(ObsNotice.LOST, notices.last())
        streaming = true
        pass(5_000)
        assertNull(notices.last())
    }

    @Test
    fun `нажатое посреди опроса видно сразу а старый ответ выделение не возвращает`() = runTest {
        val session = session()
        pass(100)
        reply = {
            delay(5_000)
            ready()
        }
        pass(3_000)
        val shown = phases.size
        session.send(ObsCommand.Scene("Перерыв"))
        assertEquals(ObsNotice.WORKING, notices.last())
        assertEquals(1, session.orders.value)
        pass(5_000)
        assertEquals(ObsCommand.Scene("Перерыв"), asked.last().command)
        assertEquals(shown, phases.size)
        scene = "Перерыв"
        pass(5_000)
        assertEquals("Перерыв", picture?.scene)
        assertEquals(0, session.orders.value)
        assertNull(notices.last())
    }

    @Test
    fun `чужой пароль не повторяем каждую секунду`() = runTest {
        reply = { ObsReply.WrongPassword }
        session()
        pass(60_000)
        assertTrue(asked.size <= 13, "${asked.size}")
        assertEquals(ObsPhase.NotReady(ObsTrouble.WRONG_PASSWORD), phases.last())
    }

    @Test
    fun `дома идём на домашний адрес а не ответил и выбираем заново`() = runTest {
        home = HOME
        session()
        pass(0)
        assertEquals(TelemetryAddress(HOME, 5000), asked.last().address)
        reply = { ObsReply.Silent("тест") }
        pass(2_000)
        assertEquals(listOf<String?>(HOME), failed)
        // одна потерянная просьба окна не меняет
        assertEquals(ObsPhase.Connected, phases.last())
        home = null
        pass(1_000)
        assertEquals(TelemetryAddress(OUTSIDE, 5000), asked.last().address)
        assertEquals(ObsPhase.NotReady(ObsTrouble.SERVER_SILENT), phases.last())
        assertNull(picture)
    }

    @Test
    fun `чего не хватает говорит сервер`() = runTest {
        val expected = listOf(
            says("closed") to ObsTrouble.OBS_CLOSED,
            says("disabled") to ObsTrouble.NOT_LINKED,
            says("password") to ObsTrouble.NOT_LINKED,
            says("unknown") to ObsTrouble.OBS_SILENT,
            says("panel") to ObsTrouble.SERVER_SILENT,
            ObsReply.OldServer to ObsTrouble.OLD_SERVER,
            ObsReply.WrongPassword to ObsTrouble.WRONG_PASSWORD,
        )
        reply = { expected.first().first }
        session()
        for ((answer, trouble) in expected) {
            reply = { answer }
            pass(5_000)
            assertEquals(ObsPhase.NotReady(trouble), phases.last())
        }
        reply = { ready() }
        pass(5_000)
        assertEquals(ObsPhase.Connected, phases.last())
    }

    @Test
    fun `скорость эфира считается между ответами`() = runTest {
        streaming = true
        session()
        pass(0)
        assertNull(picture?.stream?.kbps)
        bytes = 1_500_000
        pass(2_000)
        assertEquals(6_000, picture?.stream?.kbps)
    }

    @Test
    fun `вручную включили прямое подключение и через сервер больше не ходим`() = runTest {
        session()
        pass(0)
        settings = settings.copy(expertMode = true, obsEnabled = true, obsHost = "192.168.31.77")
        pass(60_000)
        assertTrue(asked.size == 1)
    }

    private companion object {
        const val HOME = "192.168.31.133"
        const val OUTSIDE = "203.0.113.7"
    }
}
