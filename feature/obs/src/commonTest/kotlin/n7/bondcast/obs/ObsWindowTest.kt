package n7.bondcast.obs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ObsWindowTest {

    private val orders = MutableStateFlow(0)
    private var started = 0
    private var working = 0

    private fun TestScope.window() = ObsWindow(
        session = {
            started++
            working++
            try {
                awaitCancellation()
            } finally {
                working--
            }
        },
        orders = { orders },
    ).also { backgroundScope.launch { it.run() } }

    private fun TestScope.pass(ms: Long = 0) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test
    fun `окно закрыли и сеанс кончился а открыли и начался новый`() = runTest {
        val window = window()
        pass()
        assertEquals(0, started)
        window.show(true)
        pass()
        assertEquals(1, working)
        window.show(false)
        pass()
        assertEquals(0, working)
        window.show(true)
        pass()
        assertEquals(2, started)
    }

    @Test
    fun `нажатое доделывается и после закрытия окна`() = runTest {
        val window = window()
        window.show(true)
        pass()
        orders.value = 1
        window.show(false)
        pass(10_000)
        assertEquals(1, working)
        orders.value = 0
        pass()
        assertEquals(0, working)
    }

    @Test
    fun `окно вернули пока команда шла и сеанс тот же`() = runTest {
        val window = window()
        window.show(true)
        pass()
        orders.value = 1
        window.show(false)
        pass(1_000)
        window.show(true)
        pass()
        orders.value = 0
        pass(60_000)
        assertEquals(1, working)
        assertEquals(1, started)
        window.show(false)
        pass()
        assertEquals(0, working)
    }

    @Test
    fun `зависшая команда не держит сеанс вечно`() = runTest {
        val window = window()
        window.show(true)
        pass()
        orders.value = 1
        window.show(false)
        pass(41_000)
        assertEquals(0, working)
    }
}
