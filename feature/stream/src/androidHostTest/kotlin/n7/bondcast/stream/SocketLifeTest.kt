package n7.bondcast.stream

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocketLifeTest {

    private val life = SocketLife().apply { onConnecting() }

    @Test
    fun `отказ до отметки об открытии не теряется`() {
        life.onDied(IllegalStateException("занято"))
        assertNotNull(life.onConnected())
        assertFalse(life.isOpen.value)
    }

    @Test
    fun `отказ в миг открытия не теряется`() = runTest {
        // слушатель выполняется прямо внутри отметки «открыто» — так отказ попадает ровно в прежнюю щель
        val refusal = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
            life.isOpen.collect { if (it) life.onDied(IllegalStateException("занято")) }
        }
        assertNotNull(life.onConnected())
        assertFalse(life.isOpen.value)
        refusal.cancel()
    }

    @Test
    fun `завершение без причины тоже обрыв`() {
        life.onDied(null)
        assertNotNull(life.onConnected())
    }

    @Test
    fun `после отказа новая попытка открывается`() {
        life.onDied(IllegalStateException("занято"))
        life.onConnecting()
        assertNull(life.onConnected())
        assertTrue(life.isOpen.value)
    }

    @Test
    fun `закрытый вход всегда можно открыть снова`() {
        life.onConnected()
        life.onClosed()
        assertFalse(life.isOpen.value)
    }
}
