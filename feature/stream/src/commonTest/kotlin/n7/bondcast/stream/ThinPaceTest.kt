package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThinPaceTest {
    private val pace = ThinPace()

    @Test
    fun `первые три кадра на разгон а дальше у каждого свой номер`() {
        (10L..15L).forEach { assertTrue(pace.take(it, it)) }
        assertEquals(listOf(null, null, null, 13L, 14L, 15L), List(6) { pace.onFrame() })
    }

    @Test
    fun `небольшое отставание ничего не выбрасывает`() {
        assertTrue((0L..20L).all { pace.take(it, it + 4) })
    }

    @Test
    fun `отставший кодер бросает накопленное и продолжает со свежего`() {
        repeat(5) { pace.take(it.toLong(), it.toLong()) }
        repeat(5) { pace.onFrame() }
        val taken = (5L..90L).filter { pace.take(it, maxOf(it, 80L)) }
        assertEquals((80L..90L).toList(), taken)
        assertEquals(listOf(null, null, null, 83L, 84L), List(5) { pace.onFrame() })
    }

    @Test
    fun `кадр без куска никому не принадлежит`() = assertEquals(null, pace.onFrame())
}
