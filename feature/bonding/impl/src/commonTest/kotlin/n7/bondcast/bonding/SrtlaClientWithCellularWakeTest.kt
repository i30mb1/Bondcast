package n7.bondcast.bonding

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Сотовая держится весь бондинг: сорвалась — поднимаем снова, остановили — отпускаем. */
class SrtlaClientWithCellularWakeTest {

    private var opened = 0
    private var held = 0

    private class FakeClient : SrtlaClient {
        override val links: StateFlow<List<LinkInfo>> = MutableStateFlow(emptyList())
        override val traffic = SessionTraffic()
        override suspend fun start(target: SrtlaTarget): Int = 1
        override suspend fun stop() = Unit
    }

    /** Первые [failures] соединений срываются сразу, следующее держится. */
    private fun TestScope.client(failures: Int, fail: () -> String = { "сорвалось" }) =
        SrtlaClientWithCellularWake(FakeClient(), { _, _ ->
            if (++opened <= failures) {
                fail()
            } else {
                held++
                try {
                    awaitCancellation()
                } finally {
                    held--
                }
            }
        }, backgroundScope)

    private val target = SrtlaTarget("example.org", 5000)

    @Test
    fun `сорвалась и поднята снова после паузы`() = runTest {
        client(failures = 2).start(target)
        runCurrent()
        assertEquals(1, opened)
        advanceTimeBy(SrtlaClientWithCellularWake.RETRY - 1.milliseconds)
        assertEquals(1, opened)
        advanceTimeBy(SrtlaClientWithCellularWake.RETRY + 2.milliseconds)
        assertEquals(3, opened)
        assertEquals(1, held)
    }

    @Test
    fun `исключение системы тоже срыв а не конец`() = runTest {
        client(failures = 1, fail = { error("нет доступа") }).start(target)
        advanceTimeBy(SrtlaClientWithCellularWake.RETRY + 1.milliseconds)
        assertEquals(1, held)
    }

    @Test
    fun `живую не трогаем`() = runTest {
        client(failures = 0).start(target)
        advanceTimeBy(10.minutes)
        assertEquals(1, opened)
    }

    @Test
    fun `остановка отпускает и больше не поднимает`() = runTest {
        val client = client(failures = 0)
        client.start(target)
        runCurrent()
        client.stop()
        advanceTimeBy(1.minutes)
        assertEquals(0, held)
        assertEquals(1, opened)
    }

    @Test
    fun `остановка во время паузы отменяет повтор`() = runTest {
        val client = client(failures = 1)
        client.start(target)
        runCurrent()
        client.stop()
        advanceTimeBy(1.minutes)
        assertEquals(1, opened)
    }

    @Test
    fun `новый запуск не оставляет старое соединение`() = runTest {
        val client = client(failures = 0)
        client.start(target)
        runCurrent()
        client.start(target)
        runCurrent()
        assertEquals(1, held)
        assertEquals(2, opened)
    }
}
