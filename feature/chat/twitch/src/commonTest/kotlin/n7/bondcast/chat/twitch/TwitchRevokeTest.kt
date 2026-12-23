package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwitchRevokeTest {

    private val calls = mutableListOf<Pair<String, String?>>()
    private var refreshStatus = HttpStatusCode.OK

    private val api = TwitchApi(
        HttpClient(
            MockEngine { request ->
                val form = (request.body as FormDataContent).formData
                val path = request.url.toString().substringAfterLast('/')
                calls += path to (form["token"] ?: form["refresh_token"])
                if (path == "revoke") {
                    respond("", HttpStatusCode.OK)
                } else {
                    respond("""{"access_token":"new","refresh_token":"r2","expires_in":3600,"scope":[]}""", refreshStatus, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            },
        ),
        "client",
    )

    private val tokens = TwitchTokens("old", "r1", "1", "me", emptySet(), expiresAtMs = 1_000)

    @Test
    fun `живой токен отзывается сразу`() = runTest {
        assertTrue(api.revokeAccess(tokens, nowMs = 500))
        assertEquals(listOf<Pair<String, String?>>("revoke" to "old"), calls)
    }

    @Test
    fun `устаревший токен сначала обновляется`() = runTest {
        assertTrue(api.revokeAccess(tokens, nowMs = 2_000))
        assertEquals(listOf<Pair<String, String?>>("token" to "r1", "revoke" to "new"), calls)
    }

    @Test
    fun `доступ уже отозван на сайте — отзывать нечего`() = runTest {
        refreshStatus = HttpStatusCode.BadRequest
        assertFalse(api.revokeAccess(tokens, nowMs = 2_000))
        assertEquals(1, calls.size)
    }
}
