package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionTrafficTest {

    private val traffic = ConnectionTraffic()

    @Test
    fun `переподключение начинает счёт соединения заново а итог нет`() {
        traffic.update(StreamPhase.Live(1), 500)
        traffic.update(StreamPhase.Live(1), 900)
        traffic.update(null, null)
        traffic.update(StreamPhase.Live(2), null)
        traffic.update(StreamPhase.Live(2), 100)
        assertEquals(1_000, traffic.total)
    }

    @Test
    fun `замер прежнего соединения второй раз не считается`() {
        traffic.update(StreamPhase.Live(1), 900)
        traffic.update(StreamPhase.Live(2), 900)
        assertEquals(900, traffic.total)
        traffic.update(StreamPhase.Live(2), 50)
        assertEquals(950, traffic.total)
    }

    @Test
    fun `итог назад не идёт`() {
        traffic.update(StreamPhase.Live(1), 900)
        traffic.update(StreamPhase.Live(1), 700)
        assertEquals(900, traffic.total)
    }
}
