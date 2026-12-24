package n7.bondcast.stream

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import n7.bondcast.alerts.DonationDesk
import n7.bondcast.alerts.DonationDeskState
import n7.bondcast.donations.DonationsLogin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DonationLoginTest {

    /** Сайт отвечает, когда скажет тест. Двух входов сразу, как и настоящий, не переживает: порт один. */
    private class FakeDesk : DonationDesk {
        override val state = MutableStateFlow(DonationDeskState(isAvailable = true))
        val answers = ArrayList<CompletableDeferred<DonationsLogin>>()
        private var isBusy = false

        override suspend fun login(open: (url: String) -> Unit): DonationsLogin {
            if (isBusy) return DonationsLogin.FAILED
            isBusy = true
            try {
                val answer = CompletableDeferred<DonationsLogin>().also(answers::add)
                open("https://example.com/${answers.size}")
                return answer.await()
            } finally {
                isBusy = false
            }
        }

        override fun start() = Unit
        override fun onScreen(on: Boolean) = Unit
        override fun replay(id: Long) = Unit
        override fun skip() = Unit
        override fun stop() = Unit
        override fun logout() = Unit
    }

    private class FakeBrowser : LoginBrowser {
        val calls = ArrayList<String>()
        var closeByHand: () -> Unit = {}

        override fun open(url: String, onClosed: () -> Unit) {
            calls += "open ${url.last()}"
            closeByHand = onClosed
        }

        override fun close(isBack: Boolean) {
            calls += if (isBack) "back" else "close"
        }
    }

    private val desk = FakeDesk()
    private val browser = FakeBrowser()

    private fun TestScope.login() = DonationLogin(desk, backgroundScope, testTimeSource)

    @Test
    fun `вошли - страница закрыта`() = runTest {
        val login = login()
        login.start(browser)
        runCurrent()
        assertEquals(listOf("open 1"), browser.calls)
        desk.answers.last().complete(DonationsLogin.DONE)
        runCurrent()
        assertEquals(listOf("open 1", "back"), browser.calls)
        assertFalse(login.isFailed.value)
    }

    @Test
    fun `человек отказал на сайте - страница закрыта и ошибки нет`() = runTest {
        val login = login()
        login.start(browser)
        runCurrent()
        desk.answers.last().complete(DonationsLogin.REFUSED)
        runCurrent()
        assertEquals(listOf("open 1", "back"), browser.calls)
        assertFalse(login.isFailed.value)
    }

    @Test
    fun `страницу забыли - ошибки нет и приложение вперёд не лезет`() = runTest {
        val login = login()
        login.start(browser)
        runCurrent()
        desk.answers.last().complete(DonationsLogin.ABANDONED)
        runCurrent()
        assertEquals(listOf("open 1", "close"), browser.calls)
        assertFalse(login.isFailed.value)
    }

    @Test
    fun `не вышло - об этом сказано до следующей попытки`() = runTest {
        val login = login()
        login.start(browser)
        runCurrent()
        desk.answers.last().complete(DonationsLogin.FAILED)
        runCurrent()
        assertTrue(login.isFailed.value)
        login.start(browser)
        runCurrent()
        assertFalse(login.isFailed.value)
    }

    @Test
    fun `страницу закрыли сами - вход отменён и ошибки нет`() = runTest {
        val login = login()
        login.start(browser)
        runCurrent()
        browser.closeByHand()
        runCurrent()
        assertFalse(login.isFailed.value)
        // и можно начать заново
        login.start(browser)
        runCurrent()
        assertEquals("open 2", browser.calls.last())
    }

    @Test
    fun `бросили на полпути и начали снова - прошлый вход освободил место`() = runTest {
        val login = login()
        repeat(3) {
            login.start(browser)
            runCurrent()
            advanceTimeBy(3_000)
        }
        assertEquals(listOf("open 1", "close", "open 2", "close", "open 3"), browser.calls)
        desk.answers.last().complete(DonationsLogin.DONE)
        runCurrent()
        assertFalse(login.isFailed.value)
    }

    @Test
    fun `два касания подряд - страница одна`() = runTest {
        val login = login()
        login.start(browser)
        login.start(browser)
        runCurrent()
        login.start(browser)
        runCurrent()
        assertEquals(listOf("open 1"), browser.calls)
    }
}
