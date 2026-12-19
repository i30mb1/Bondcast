package n7.srtla

import n7.srtla.abr.HopelessLoss
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HopelessLossTest {
    private val loss = HopelessLoss()
    private fun at(ms: Int, lost: Boolean = false, dropped: Boolean = false) = loss.update(lost, dropped, 1_000_000_000L + ms * 1_000_000L)

    @Test
    fun `одиночный выброс это длинный ключевой кадр а не потеря`() {
        assertFalse(at(0, dropped = true))
        assertFalse(at(200, dropped = true))
        assertFalse(at(400))
        assertFalse(at(800, dropped = true))
        assertFalse(loss.recent(2_000_000_000L))
    }

    @Test
    fun `выброс без перерыва это потеря`() {
        assertFalse(at(0, dropped = true))
        assertFalse(at(400, dropped = true))
        assertTrue(at(600, dropped = true))
        assertTrue(loss.recent(3_000_000_000L))
        assertFalse(loss.recent(12_000_000_000L))
    }

    @Test
    fun `потерю из счётчика видно сразу`() = assertTrue(at(0, lost = true))
}
