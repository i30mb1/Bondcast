package n7.bondcast.stream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeSearch
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.StreamSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ServerTroublesTest {

    private val phase = MutableStateFlow<StreamPhase>(StreamPhase.Idle)
    private val settings = MutableStateFlow(
        StreamSettings(
            bondingEnabled = true,
            srtlaHost = "203.0.113.7",
            srtlaPort = 5000,
            homeHost = "192.168.31.133",
            telemetryPassword = "k7m2pqrs",
        ),
    )
    private var access = LocalAccess.GRANTED
    private val asked = mutableListOf<HomeServer>()
    private var answer: HomeSearch.Result? = SILENT

    private fun TestScope.troubles() = ServerTroubles(
        phase,
        settings,
        probe = {
            asked += it
            delay(1_000)
            answer
        },
        access = { access },
        scope = backgroundScope,
    ).trouble.also { runCurrent() }

    private fun TestScope.go(next: StreamPhase, ms: Long = 1_001) {
        phase.value = next
        advanceTimeBy(ms)
    }

    private fun TestScope.fail(attempts: Int) {
        for (attempt in 1..attempts) {
            go(StreamPhase.Connecting, 12_000)
            go(StreamPhase.Retrying(attempt, "не отвечает"))
        }
    }

    @Test
    fun `молчат оба адреса и после первой же неудачи понятно почему`() = runTest {
        val trouble = troubles()
        go(StreamPhase.Connecting, 12_000)
        assertNull(trouble.value)
        assertEquals(0, asked.size, "пока идёт первая попытка сервер не трогаем")
        go(StreamPhase.Retrying(1, "не отвечает"))
        assertEquals(ServerTrouble.NO_ANSWER, trouble.value)
        // следующая попытка объяснение не прячет
        go(StreamPhase.Connecting)
        assertEquals(ServerTrouble.NO_ANSWER, trouble.value)
        go(StreamPhase.Live(0))
        assertNull(trouble.value)
    }

    @Test
    fun `сменённый пароль не похож на молчание`() = runTest {
        answer = SILENT.copy(wrongPassword = true)
        // об этом говорим и без доступа к домашней сети: ответил внешний адрес
        access = LocalAccess.DENIED
        val trouble = troubles()
        fail(1)
        assertEquals(ServerTrouble.PASSWORD_CHANGED, trouble.value)
    }

    @Test
    fun `домой не пускают и эфир не вышел`() = runTest {
        access = LocalAccess.DENIED
        val trouble = troubles()
        fail(2)
        assertEquals(ServerTrouble.NO_LOCAL_ACCESS, trouble.value)
        // разрешили в настройках
        access = LocalAccess.GRANTED
        advanceTimeBy(6_001)
        assertEquals(ServerTrouble.NO_ANSWER, trouble.value)
    }

    @Test
    fun `эфир идёт через внешний адрес и про запрет молчим`() = runTest {
        access = LocalAccess.DENIED
        val trouble = troubles()
        go(StreamPhase.Connecting)
        go(StreamPhase.Live(0), 60_000)
        assertNull(trouble.value)
        assertEquals(0, asked.size)
    }

    @Test
    fun `эфир через внешний адрес моргнул и запрет ни при чём`() = runTest {
        access = LocalAccess.DENIED
        answer = HomeSearch.Result(host = null, answered = true)
        val trouble = troubles()
        go(StreamPhase.Live(0), 60_000)
        go(StreamPhase.Retrying(1, "оборвалось"), 4_000)
        go(StreamPhase.Connecting, 4_000)
        assertNull(trouble.value)
        go(StreamPhase.Live(0))
        // а когда не выходит раз за разом дело уже может быть и в нём
        fail(2)
        assertEquals(ServerTrouble.NO_LOCAL_ACCESS, trouble.value)
    }

    @Test
    fun `пароль сменён и об этом говорим даже когда сервер устал отвечать`() = runTest {
        answer = SILENT.copy(wrongPassword = true)
        val trouble = troubles()
        fail(1)
        answer = SILENT
        go(StreamPhase.Connecting, 12_000)
        assertEquals(ServerTrouble.PASSWORD_CHANGED, trouble.value)
        go(StreamPhase.Retrying(2, "не отвечает"), 12_000)
        assertEquals(ServerTrouble.PASSWORD_CHANGED, trouble.value)
        // на сервере вернули прежний пароль
        answer = HomeSearch.Result(host = null, answered = true)
        advanceTimeBy(12_000)
        assertEquals(ServerTrouble.REFUSES, trouble.value)
        // у следующего эфира пароль может быть уже верным
        answer = SILENT.copy(wrongPassword = true)
        advanceTimeBy(12_000)
        go(StreamPhase.Idle)
        answer = SILENT
        fail(1)
        assertEquals(ServerTrouble.NO_ANSWER, trouble.value)
    }

    @Test
    fun `сервер отвечает а эфир не берёт`() = runTest {
        answer = HomeSearch.Result(host = "192.168.31.133", answered = true)
        val trouble = troubles()
        fail(1)
        assertNull(trouble.value, "первый раз мешает и прежний эфир")
        fail(2)
        assertEquals(ServerTrouble.REFUSES, trouble.value)
    }

    @Test
    fun `система не говорит о доступе и мы подсказываем оба варианта`() = runTest {
        access = LocalAccess.UNKNOWN
        val trouble = troubles()
        fail(1)
        assertEquals(ServerTrouble.NO_ANSWER_OR_ACCESS, trouble.value)
    }

    @Test
    fun `с одним адресом и с сотовой молчим`() = runTest {
        val trouble = troubles()
        answer = null
        fail(3)
        assertNull(trouble.value)
        go(StreamPhase.Idle)
        settings.value = settings.value.copy(homeHost = "")
        asked.clear()
        fail(3)
        assertNull(trouble.value)
        assertEquals(0, asked.size)
    }

    @Test
    fun `код отсканировали заново а эфир всё ещё со старым паролем`() = runTest {
        val trouble = troubles()
        fail(1)
        settings.value = settings.value.copy(telemetryPassword = "новый")
        fail(2)
        assertEquals(setOf("k7m2pqrs"), asked.map { it.password }.toSet())
        go(StreamPhase.Idle)
        assertNull(trouble.value)
        fail(1)
        assertEquals("новый", asked.last().password)
    }

    private companion object {
        val SILENT = HomeSearch.Result(host = null, answered = false)
    }
}
