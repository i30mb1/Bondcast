package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Весь путь доната — от сервиса до экрана — на настоящих соединениях. */
class DonationAlertsTest {

    private val service = FakeDonationAlerts()
    private val memory = FakeMemory()
    private val http = HttpClient { install(WebSockets) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val got = MutableStateFlow(emptyList<Donation>())

    @AfterTest
    fun stop() {
        scope.cancel()
        http.close()
        service.stop()
    }

    private suspend fun phone(quietMs: Long = 25_000, answerMs: Long = 5_000): DonationAlertsImpl {
        val root = service.root()
        val url = service.socketUrl()
        val phone = DonationAlertsImpl(DonationsApi(http, root), { CentrifugoSocket.open(http, url, it, quietMs, answerMs) }, memory, LoginPage("1"), firstPauseMs = 20)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { phone.donations.collect { donation -> got.update { it + donation } } }
        phone.start()
        return phone
    }

    private suspend fun ids(count: Int): List<Long> = got.first { it.size >= count }.map { it.id }

    private fun check(block: suspend () -> Unit) = runBlocking { withTimeout(5_000) { block() } }

    @Test
    fun `вошли впервые - старые донаты не играют и новый приходит целиком`() = check {
        service.history.value = listOf(3, 2, 1)
        val phone = phone()
        assertEquals(DonationsState.LOGGED_OUT, phone.state.value)
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
        service.push(4)
        assertEquals(listOf(4L), ids(1))
        assertEquals(Donation(4, "Лена", "Привет №4", 500.0, "RUB"), got.value.single())
    }

    @Test
    fun `обрыв - пропущенное догоняем по порядку и ничего не повторяем`() = check {
        val phone = phone()
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
        service.push(1)
        ids(1)
        service.history.value = listOf(6, 5, 4, 3, 2, 1)
        service.drop(1)
        assertEquals(listOf<Long>(1, 2, 3, 4, 5, 6), ids(6))
        assertEquals(listOf(false, true, true, true, true, true), got.value.map { it.isLate })
        service.push(7, listener = 2)
        assertEquals(7, ids(7).last())
        assertEquals(DonationsState.LIVE, phone.state.value)
    }

    @Test
    fun `перезапуск приложения - вход и номера помнятся`() = check {
        memory.write("token", service.goodToken)
        memory.write("user", "7")
        memory.write("seen", "1,2")
        service.history.value = listOf(3, 2, 1)
        phone()
        assertEquals(listOf(3L), ids(1))
    }

    @Test
    fun `платежи пришли не по порядку - младший не пропал`() = check {
        val phone = phone()
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
        service.push(10)
        service.push(9)
        assertEquals(listOf<Long>(10, 9), ids(2))
        service.push(10)
        service.push(11)
        assertEquals(listOf<Long>(10, 9, 11), ids(3))
    }

    @Test
    fun `ключ не подошёл - просим войти и больше не стучимся`() = check {
        val phone = phone()
        phone.remember("old")
        phone.state.first { it == DonationsState.NEEDS_LOGIN }
        delay(150)
        assertEquals(1, service.visits.value)
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
    }

    @Test
    fun `сбой сервиса - пробуем снова и из аккаунта не выходим`() = check {
        service.refusal = 500
        val phone = phone()
        phone.remember(service.goodToken)
        service.visits.first { it >= 3 }
        assertEquals(DonationsState.CONNECTING, phone.state.value)
        service.refusal = null
        phone.state.first { it == DonationsState.LIVE }
    }

    @Test
    fun `соединение онемело - замечаем и открываем новое`() = check {
        val phone = phone(quietMs = 60, answerMs = 400)
        phone.remember(service.goodToken)
        service.listener(1)
        while (service.pings < 2) delay(20)
        service.isMute = true
        service.visits.first { it >= 2 }
        service.isMute = false
        service.listener(2)
        assertTrue(got.value.isEmpty())
    }

    @Test
    fun `оборвалось посреди подключения - подключаемся заново`() = check {
        service.breaksOnPass = true
        val phone = phone()
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
        assertEquals(2, service.visits.value)
        service.push(1)
        assertEquals(listOf(1L), ids(1))
    }

    @Test
    fun `вошли другим стримером - чужие номера забыты`() = check {
        memory.write("token", service.goodToken)
        memory.write("user", "8")
        memory.write("seen", "1")
        service.history.value = listOf(3, 2)
        phone().state.first { it == DonationsState.LIVE }
        service.push(4)
        assertEquals(listOf(4L), ids(1))
    }

    @Test
    fun `вышли - ключа не осталось`() = check {
        val phone = phone()
        phone.remember(service.goodToken)
        phone.state.first { it == DonationsState.LIVE }
        phone.logout()
        phone.state.first { it == DonationsState.LOGGED_OUT }
        assertTrue(memory.saved.value.isEmpty())
    }

    @Test
    fun `голосовой донат и непонятные поля`() {
        fun read(json: String) = DonationJson.donation(DonationJson.read(json)!!, isLate = false)
        val voice = read("""{"id":"5","username":null,"message_type":"audio","message":"https://a/b.wav","amount":"10.5","currency":"USD","amount_in_user_currency":900}""")
        assertEquals(Donation(5, "", "", 10.5, "USD", 900.0, "https://a/b.wav"), voice)
        assertEquals(null, read("""{"id":5,"username":"Лена"}"""))
        assertEquals(null, read("""{"id":5,"message_type":"audio","message":"javascript:1","amount":1,"currency":"RUB"}""")!!.voiceUrl)
    }
}
