package n7.bondcast.chat.twitch

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

/** HTTP-вызовы Twitch без сети: MockEngine проверяет запрос и подставляет ответ. */
class TwitchApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): TwitchApi {
        val engine = MockEngine { request ->
            requests += request
            handler(request)
        }
        return TwitchApi(HttpClient(engine), CLIENT_ID)
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun HttpRequestData.form(): Map<String, String?> =
        (body as FormDataContent).formData.let { form -> form.names().associateWith { form[it] } }

    @Test
    fun `код устройства — форма запроса и разбор ответа`() = runTest {
        val api = api {
            json("""{"device_code":"dev","user_code":"ABCD-EFGH","verification_uri":"https://www.twitch.tv/activate","expires_in":1800}""")
        }

        val code = api.requestDeviceCode(listOf("user:read:chat", "channel:read:stream_key"))

        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://id.twitch.tv/oauth2/device", request.url.toString())
        assertEquals(mapOf("client_id" to CLIENT_ID, "scopes" to "user:read:chat channel:read:stream_key"), request.form())
        assertEquals(DeviceCode("dev", "ABCD-EFGH", "https://www.twitch.tv/activate", 1800, 5), code)
    }

    @Test
    fun `опрос токена — ждём подтверждения и забираем пару токенов`() = runTest {
        val replies = ArrayDeque(
            listOf(
                """{"status":400,"message":"authorization_pending"}""" to HttpStatusCode.BadRequest,
                """{"access_token":"a1","refresh_token":"r1","expires_in":3600,"scope":["user:read:chat"]}""" to HttpStatusCode.OK,
                """{"status":400,"message":"invalid device code"}""" to HttpStatusCode.BadRequest,
            ),
        )
        val api = api {
            val (body, status) = replies.removeFirst()
            json(body, status)
        }

        assertEquals(TokenResult.Pending, api.pollToken("dev", listOf("user:read:chat")))
        assertEquals(TokenResult.Success("a1", "r1", 3600, setOf("user:read:chat")), api.pollToken("dev", listOf("user:read:chat")))
        assertEquals(TokenResult.Failed("invalid device code"), api.pollToken("dev", listOf("user:read:chat")))

        val form = requests.first().form()
        assertEquals("dev", form["device_code"])
        assertEquals("urn:ietf:params:oauth:grant-type:device_code", form["grant_type"])
    }

    @Test
    fun `обновление токена — refresh_token в форме`() = runTest {
        val api = api { json("""{"access_token":"a2","refresh_token":"r2"}""") }

        val result = api.refresh("r1")

        assertEquals(TokenResult.Success("a2", "r2", 14400, emptySet()), result)
        assertEquals(mapOf("client_id" to CLIENT_ID, "grant_type" to "refresh_token", "refresh_token" to "r1"), requests.single().form())
    }

    @Test
    fun `validate шлёт OAuth-заголовок и не падает на 401`() = runTest {
        var status = HttpStatusCode.OK
        val api = api {
            json("""{"client_id":"c","login":"cool_user","scopes":["user:read:chat"],"user_id":"42","expires_in":5000}""", status)
        }

        assertEquals(ValidateResult("42", "cool_user", setOf("user:read:chat"), 5000), api.validate("tok"))
        assertEquals("OAuth tok", requests.single().headers[HttpHeaders.Authorization])

        status = HttpStatusCode.Unauthorized
        assertNull(api.validate("tok"))
    }

    @Test
    fun `подписка EventSub — JSON с транспортом websocket и заголовки Helix`() = runTest {
        val api = api { json("{}", HttpStatusCode.Accepted) }
        val condition = buildJsonObject {
            put("broadcaster_user_id", "1")
            put("user_id", "42")
        }

        val code = api.createEventSubSubscription("tok", "channel.chat.message", "1", condition, "sess")

        assertEquals(202, code)
        val request = requests.single()
        assertEquals("https://api.twitch.tv/helix/eventsub/subscriptions", request.url.toString())
        assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
        assertEquals(CLIENT_ID, request.headers["Client-Id"])
        val body = assertIs<TextContent>(request.body)
        assertEquals("application/json", body.contentType.toString())
        val json = parseObject(body.text)
        assertEquals("channel.chat.message", json.string("type"))
        assertEquals(condition, json.obj("condition"))
        assertEquals("websocket", json.obj("transport").string("method"))
        assertEquals("sess", json.obj("transport").string("session_id"))
    }

    @Test
    fun `зрители чата — параметры запроса и курсор следующей страницы`() = runTest {
        val api = api {
            json("""{"data":[{"user_id":"1","user_login":"a","user_name":"A"},{"user_id":"2","user_login":"b","user_name":"B"}],"pagination":{"cursor":"next"},"total":7}""")
        }

        val page = api.getChatters("tok", "1", "42", cursor = "prev")

        assertEquals(ChattersPage(7, listOf("A", "B"), "next"), page)
        val url = requests.single().url
        assertEquals("/helix/chat/chatters", url.encodedPath)
        assertEquals("1", url.parameters["broadcaster_id"])
        assertEquals("42", url.parameters["moderator_id"])
        assertEquals("100", url.parameters["first"])
        assertEquals("prev", url.parameters["after"])
    }

    @Test
    fun `значки и пользователь — разбор ответов Helix`() = runTest {
        val api = api { request ->
            when (request.url.encodedPath) {
                "/helix/chat/badges" -> json(
                    """{"data":[{"set_id":"subscriber","versions":[{"id":"12","image_url_1x":"u1","image_url_2x":"u2"},{"id":"0","image_url_1x":"only1x"}]}]}""",
                )

                "/helix/users" -> json("""{"data":[{"id":"99","login":"streamer"}]}""")
                else -> json("{}", HttpStatusCode.NotFound)
            }
        }

        assertEquals(mapOf("subscriber/12" to "u2", "subscriber/0" to "only1x"), api.getChannelBadges("tok", "1"))
        assertEquals("99" to "streamer", api.getUser("tok", "streamer"))
        assertEquals("streamer", requests.last().url.parameters["login"])
        assertEquals(emptyMap(), api.getGlobalBadges("tok"))
        assertNull(api.getStreamKey("tok", "1"))
    }

    @Test
    fun `сбой Twitch не выдаём за отсутствие канала`() = runTest {
        var code = HttpStatusCode.OK
        val api = api { json("""{"data":[]}""", code) }
        assertNull(api.getUser("tok", "nobody"))
        code = HttpStatusCode.BadRequest
        assertNull(api.getUser("tok", "с пробелом"))
        for (failure in listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.ServiceUnavailable, HttpStatusCode.Unauthorized)) {
            code = failure
            assertFailsWith<IOException> { api.getUser("tok", "lena") }
        }
    }

    private companion object {
        const val CLIENT_ID = "client-123"
    }
}
