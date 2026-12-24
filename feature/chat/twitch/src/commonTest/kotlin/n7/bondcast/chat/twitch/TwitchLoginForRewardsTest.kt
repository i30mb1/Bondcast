package n7.bondcast.chat.twitch

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Повторный вход ради нового права: прежний не должен пострадать, чем бы он ни кончился. */
class TwitchLoginForRewardsTest {

    private val twitch = FakeTwitch()
    private val secrets = MemorySecrets().apply { logIn() }
    private val session = twitchSession(twitch.http, secrets, "client")
    private val old = FakeTwitch.TOKEN + FakeTwitch.SELF

    @AfterTest
    fun tearDown() {
        twitch.close()
    }

    private fun test(block: suspend CoroutineScope.() -> Unit): Unit = runBlocking { withTimeout(20_000, block) }

    private suspend fun awaitLoggedIn(match: (TwitchAuthState.LoggedIn) -> Boolean) =
        session.authState.first { it is TwitchAuthState.LoggedIn && match(it) } as TwitchAuthState.LoggedIn

    @Test
    fun `пока код не ввели прежний вход работает`() = test {
        twitch.tokenRefusal = "authorization_pending"
        session.startDeviceLogin()
        val state = awaitLoggedIn { it.again != null }
        assertEquals("streamer", state.login)
        assertEquals("ABCD", state.pendingCode?.userCode)
        assertEquals(old, session.accessToken())

        // «Войти» нажали снова: код тот же, страницу пора открыть ещё раз
        session.startDeviceLogin()
        assertEquals(1, awaitLoggedIn { it.again?.attempt == 1 }.again?.attempt)

        twitch.tokenRefusal = null
        awaitLoggedIn { it.again == null && it.scopes == setOf("user:read:chat") }
    }

    @Test
    fun `отказались на сайте — прежний вход на месте`() = test {
        twitch.tokenRefusal = "access_denied"
        session.startDeviceLogin()
        val state = awaitLoggedIn { it.againFailed }
        assertNull(state.again)
        assertEquals(old, session.accessToken())
        assertNotNull(TokenStoreImpl(secrets).load())
        assertEquals(emptyList(), twitch.revoked.value)
    }

    @Test
    fun `без сети повторный вход не начался а прежний на месте`() = test {
        twitch.offline = true
        session.startDeviceLogin()
        awaitLoggedIn { it.againFailed }
        assertEquals(FakeTwitch.SELF, session.userId)
        twitch.offline = false
        session.startDeviceLogin()
        awaitLoggedIn { !it.againFailed && it.scopes.isNotEmpty() }
    }

    @Test
    fun `вошли другим — доступ прежнего отозван`() = test {
        twitch.account = "77"
        session.startDeviceLogin()
        awaitLoggedIn { it.login == "user77" }
        twitch.revoked.first { it == listOf(old) }
    }

    @Test
    fun `вышли посреди повторного входа — это выход а не ошибка`() = test {
        twitch.tokenRefusal = "authorization_pending"
        session.startDeviceLogin()
        awaitLoggedIn { it.again != null }
        session.logout()
        delay(500)
        assertEquals(TwitchAuthState.LoggedOut, session.authState.value)
        assertNull(session.userId)
        twitch.revoked.first { it == listOf(old) }
    }

    private fun refreshToken() = TokenStoreImpl(secrets).load()?.refreshToken

    @Test
    fun `обновление токена доводится до конца даже если спросивший ушёл`() = test {
        secrets.logIn(expiresAtMs = 0)
        val session = twitchSession(twitch.http, secrets, "client")
        twitch.tokenAllowed.value = false
        val asking = async(Dispatchers.Default) { session.accessToken() }
        twitch.tokenAsked.first { it == 1 }
        // награды попросили заново — прежний запрос отменён, а Twitch уже погасил прежний refresh-токен
        asking.cancelAndJoin()
        twitch.tokenAllowed.value = true
        while (refreshToken() != "r") delay(10)
        assertEquals(old, session.accessToken())
        assertEquals(1, twitch.tokenAsked.value)
    }

    @Test
    fun `сбой Twitch при обновлении — не выход из аккаунта`() = test {
        secrets.logIn(expiresAtMs = 0)
        val session = twitchSession(twitch.http, secrets, "client")
        for (code in listOf(HttpStatusCode.BadGateway, HttpStatusCode.TooManyRequests, HttpStatusCode.OK)) {
            twitch.tokenOutage = code
            assertNull(session.accessToken())
            assertEquals("refresh", refreshToken())
        }
        twitch.tokenOutage = null
        assertEquals(old, session.accessToken())
    }

    @Test
    fun `новый токен сохранён до проверки и выход во время неё остаётся выходом`() = test {
        secrets.logIn(expiresAtMs = 0)
        val session = twitchSession(twitch.http, secrets, "client")
        twitch.validateAllowed.value = false
        val asking = async(Dispatchers.Default) { session.accessToken() }
        twitch.validateAsked.first { it == 1 }
        assertEquals("r", refreshToken())
        session.logout()
        twitch.validateAllowed.value = true
        asking.await()
        assertEquals(TwitchAuthState.LoggedOut, session.authState.value)
        assertNull(refreshToken())
        assertNull(session.userId)
    }
}
