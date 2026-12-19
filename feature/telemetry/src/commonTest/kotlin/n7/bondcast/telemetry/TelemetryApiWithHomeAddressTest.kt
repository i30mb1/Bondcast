package n7.bondcast.telemetry

import kotlinx.coroutines.test.runTest
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.TelemetryAddress
import n7.bondcast.settings.TelemetryCheck
import kotlin.test.Test
import kotlin.test.assertEquals

class TelemetryApiWithHomeAddressTest {

    private val outside = TelemetryAddress("203.0.113.7", 5001)
    private val home = TelemetryAddress("192.168.31.133", 5000)
    private val server = TelemetryServer(outside, "k7m2pqrs", HomeServer(listOf(home.host), outside.host, outside.port, "k7m2pqrs"))

    private var atHome = true
    private var forgotten = 0
    private val failed = ArrayList<String?>()
    private var result: SendResult = SendResult.Received(1, matched = true)
    private val sentTo = ArrayList<TelemetryAddress>()
    private val checks = HashMap<TelemetryAddress, TelemetryCheck>()

    private val api = TelemetryApiWithHomeAddress(
        object : TelemetryApi {
            override suspend fun send(server: TelemetryServer, session: String, offset: Long, body: ByteArray, timeoutMs: Long): SendResult {
                sentTo += server.address
                return result
            }

            override suspend fun ping(server: TelemetryServer): TelemetryCheck {
                sentTo += server.address
                return checks[server.address] ?: TelemetryCheck.OK
            }
        },
        object : HomeRoute {
            override suspend fun hostFor(server: HomeServer): String? = home.host.takeIf { atHome }
            override fun failed(host: String?) {
                failed += host
            }
            override fun forget() {
                forgotten++
            }
        },
    )

    private suspend fun send(server: TelemetryServer = this.server) = api.send(server, "efir-0001", 0, byteArrayOf(1), 1_000)

    @Test
    fun `дома данные идут на домашний адрес а на улице на внешний`() = runTest {
        send()
        atHome = false
        send()
        assertEquals(listOf(home, outside), sentTo)
        assertEquals(emptyList(), failed)
    }

    @Test
    fun `не дошло и следующая попытка выбирает адрес заново`() = runTest {
        result = SendResult.Failed
        assertEquals(SendResult.Failed, send())
        atHome = false
        send()
        assertEquals(listOf<String?>(home.host, null), failed)
    }

    @Test
    fun `проверка в настройках не верит старому ответу`() = runTest {
        assertEquals(TelemetryCheck.OK, api.ping(server))
        assertEquals(listOf(home), sentTo)
        assertEquals(1, forgotten)
    }

    @Test
    fun `дома пароль сменился а внешний адрес не открывается`() = runTest {
        // сервер домашний адрес не подтвердил: ответ с другим паролем подтверждением не бывает
        atHome = false
        checks[outside] = TelemetryCheck.NO_ANSWER
        checks[home] = TelemetryCheck.WRONG_PASSWORD
        assertEquals(TelemetryCheck.WRONG_PASSWORD, api.ping(server))
        // остальным ответам неподтверждённого адреса веры нет
        checks[home] = TelemetryCheck.UNEXPECTED
        assertEquals(TelemetryCheck.NO_ANSWER, api.ping(server))
    }

    @Test
    fun `адрес один и всё как раньше`() = runTest {
        send(server.copy(home = null))
        assertEquals(listOf(outside), sentTo)
    }
}
