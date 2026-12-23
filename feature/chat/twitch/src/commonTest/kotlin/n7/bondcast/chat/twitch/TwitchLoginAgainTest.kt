package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class TwitchLoginAgainTest {

    private var codes = 0
    private val session = TwitchSessionImpl(
        TwitchApi(
            HttpClient(
                MockEngine {
                    codes++
                    val body = """{"device_code":"dev","user_code":"CODE-$codes","verification_uri":"https://www.twitch.tv/activate","expires_in":1800,"interval":600}"""
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ),
            "client",
        ),
        object : TokenStore {
            override fun load(): TwitchTokens? = null
            override fun save(tokens: TwitchTokens) = Unit
            override fun clear() = Unit
        },
    )

    @Test
    fun `повторное «Войти» открывает страницу снова с тем же кодом`() = runBlocking {
        withTimeout(10_000) {
            session.startDeviceLogin()
            val first = session.authState.first { it is TwitchAuthState.AwaitingCode } as TwitchAuthState.AwaitingCode

            session.startDeviceLogin()

            assertEquals(first.copy(attempt = 1), session.authState.value)
            assertEquals(1, codes)
        }
        session.logout()
    }
}
