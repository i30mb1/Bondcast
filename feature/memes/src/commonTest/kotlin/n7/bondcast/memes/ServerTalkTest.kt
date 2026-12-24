package n7.bondcast.memes

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import n7.bondcast.home.HomeRoute
import n7.bondcast.home.HomeServer
import n7.bondcast.settings.TelemetryAddress
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ServerTalkTest {

    private val server = MemeServer(
        TelemetryAddress("203.0.113.7", 5001),
        "secret",
        HomeServer(listOf("192.168.31.133"), "203.0.113.7", 5001, "secret"),
    )
    private val asked = ArrayList<String>()
    private val failed = ArrayList<String?>()
    private var home: String? = "192.168.31.133"
    private var answer: Pair<Int, String> = 200 to "ответ"
    private var stamp = "v1-rewards"
    private var isOffline = false

    private val route = object : HomeRoute {
        override suspend fun hostFor(server: HomeServer): String? = home
        override fun failed(host: String?) {
            failed += host
        }
        override fun forget() = Unit
    }

    private val http = HttpClient(
        MockEngine {
            asked += "${it.url} ${it.headers["X-Bondcast-Session"]} ${it.body.toByteArray().decodeToString()}"
            if (isOffline) throw IOException("обрыв")
            val sign = "$stamp\nN\n${answer.second}".encodeUtf8().hmacSha256("secret".encodeUtf8()).hex()
            respond(answer.second, HttpStatusCode.fromValue(answer.first), headersOf("X-Bondcast-Sign", sign))
        },
    ) { memesDefaults() }

    private val talk = ServerTalkWithHomeAddress(ServerTalkImpl(http, now = { 1 }, nonce = { "N" }), route)

    private suspend fun ask() = talk.ask(server, ServerQuestion("/v1/rewards", "rewards", "v1-rewards", maxReply = 100) { "тело $it".encodeToByteArray() })

    @Test
    fun `дома и на улице — свой адрес`() = runTest {
        assertEquals(ServerReply.Own("ответ"), ask())
        home = null
        ask()
        assertEquals(listOf("http://192.168.31.133:5000/v1/rewards rewards тело N", "http://203.0.113.7:5001/v1/rewards rewards тело N"), asked)
        assertEquals(emptyList(), failed)
        isOffline = true
        assertIs<ServerReply.Silent>(ask())
        assertEquals(listOf<String?>(null), failed)
    }

    @Test
    fun `подпись от другого вида вопросов не подходит`() = runTest {
        stamp = "v1-memes"
        assertEquals(ServerReply.Silent("чужая подпись"), ask())
        answer = 409 to ""
        assertEquals(ServerReply.Refused(409), ask())
    }

    @Test
    fun `пароль в журнал не попадёт`() {
        assertEquals(false, "secret" in server.toString())
    }
}
