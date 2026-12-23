package n7.bondcast.steps

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StepsStatusTest {

    @Test
    fun `рамка в эфире только когда шагомер считает`() {
        assertEquals(listOf(StepsStatus.READY), StepsStatus.entries.filter { it.onAir(wanted = true) })
    }

    @Test
    fun `переключатель не гаснет пока шагомер отвечает`() {
        assertEquals(listOf(StepsStatus.CHECKING, StepsStatus.READY), StepsStatus.entries.filter { it.switchedOn(wanted = true) })
    }

    @Test
    fun `выключенный счётчик не показывается ни в каком состоянии`() {
        for (status in StepsStatus.entries) {
            assertFalse(status.onAir(wanted = false), "$status")
            assertFalse(status.switchedOn(wanted = false), "$status")
        }
    }
}
