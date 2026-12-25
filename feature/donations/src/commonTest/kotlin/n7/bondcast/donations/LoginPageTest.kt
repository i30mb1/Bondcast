package n7.bondcast.donations

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.utils.io.core.use
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Браузер — настоящие запросы к странице возврата. */
class LoginPageTest {

    private val browser = HttpClient()
    private val port = freePort()
    private val here = "http://127.0.0.1:$port/donations"

    @AfterTest
    fun stop() = browser.close()

    private fun check(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30_000, block) }

    /** Свободный прямо сейчас: наугад попадали бы и на занятый, и на закрытый системой. */
    private fun freePort(): Int = runBlocking {
        val closing = Job()
        SelectorManager(Dispatchers.IO + closing).use { selector ->
            aSocket(selector).tcp().bind("127.0.0.1", 0).use { (it.localAddress as InetSocketAddress).port }
        }.also {
            closing.complete()
            closing.join()
        }
    }

    private suspend fun CoroutineScope.start(): Pair<Url, Deferred<LoginAnswer>> {
        val opened = CompletableDeferred<String>()
        val answer = async { LoginPage("42", port).ask { opened.complete(it) } }
        return Url(opened.await()) to answer
    }

    @Test
    fun `вошли - ключ у приложения`() = check {
        val (url, answer) = start()
        assertEquals("www.donationalerts.com", url.host)
        assertEquals("42", url.parameters["client_id"])
        assertEquals("token", url.parameters["response_type"])
        assertEquals("http://127.0.0.1:8081/donations", url.parameters["redirect_uri"])
        assertTrue("location.hash" in browser.get(here).bodyAsText())
        val reply = browser.post(here) { setBody("access_token=a.b-c&token_type=Bearer&expires_in=1&state=${url.parameters["state"]}") }
        assertEquals(200, reply.status.value)
        assertEquals(LoginAnswer.Key("a.b-c"), answer.await())
    }

    @Test
    fun `чужой ключ не берём и ждём дальше`() = check {
        val (url, answer) = start()
        assertEquals(403, browser.post(here) { setBody("access_token=чужой&state=угадал") }.status.value)
        assertEquals(404, browser.get("http://127.0.0.1:$port/favicon.ico").status.value)
        browser.post(here) { setBody("error=access_denied&state=${url.parameters["state"]}") }
        assertEquals(LoginAnswer.Refused, answer.await())
    }

    @Test
    fun `передумали - порт свободен и войти можно снова`() = check {
        start().second.cancelAndJoin()
        val (url, answer) = start()
        browser.post(here) { setBody("access_token=k&state=${url.parameters["state"]}") }
        assertEquals(LoginAnswer.Key("k"), answer.await())
    }

    @Test
    fun `никто не вернулся - это не поломка и порт свободен`() = check {
        assertEquals(LoginAnswer.Abandoned, LoginPage("42", port, wait = 100.milliseconds).ask { })
        start().second.cancelAndJoin()
    }

    @Test
    fun `порт занят - не падаем`() = check {
        val (_, first) = start()
        assertEquals(LoginAnswer.Nothing, LoginPage("42", port).ask { })
        first.cancelAndJoin()
    }

    /** Выполняет по одному шагу, когда скажет тест. */
    private class ByHand : CoroutineDispatcher() {
        private val steps = Channel<Runnable>(Channel.UNLIMITED)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            steps.trySend(block)
        }

        suspend fun step() = steps.receive().run()
    }

    @Test
    fun `передумали в тот миг когда зашёл браузер - его не бросаем и сами не зависаем`() = check {
        val hand = ByHand()
        val opened = CompletableDeferred<Unit>()
        val answer = async(hand) { LoginPage("42", port).ask { opened.complete(Unit) } }
        while (!opened.isCompleted) hand.step()
        // страница начала ждать браузер
        hand.step()
        val closing = Job()
        SelectorManager(Dispatchers.IO + closing).use { selector ->
            aSocket(selector).tcp().connect("127.0.0.1", port).use { guest ->
                // соединение принято, но говорить с ним ещё не начали
                hand.step()
                answer.cancel()
                val rest = launch { while (true) hand.step() }
                assertNull(runCatching { guest.openReadChannel().readUTF8Line() }.getOrNull())
                answer.join()
                rest.cancel()
            }
        }
        closing.complete()
        closing.join()
    }
}
