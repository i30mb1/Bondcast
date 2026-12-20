package n7.srtla

import n7.srtla.abr.RttNorm
import kotlin.test.Test
import kotlin.test.assertEquals

class RttNormTest {

    private val sec = 1_000_000_000L

    @Test
    fun `наименьший за последние секунды а не за весь эфир`() {
        val norm = RttNorm()
        norm.onRtt(8, 0)
        for (s in 1..10) norm.onRtt(70 + s, s * sec)
        assertEquals(8, norm.ms)
        norm.onRtt(90, 11 * sec)
        assertEquals(71, norm.ms)
    }

    @Test
    fun `короткая заминка норму не меняет`() {
        val norm = RttNorm()
        norm.onRtt(40, 0)
        for (s in 1..8) norm.onRtt(s * 500, s * sec)
        assertEquals(40, norm.ms)
        norm.onRtt(45, 9 * sec)
        norm.onRtt(60, 15 * sec)
        assertEquals(45, norm.ms)
    }

    @Test
    fun `нулевой замер не считается и сброс забывает всё`() {
        val norm = RttNorm()
        norm.onRtt(0, 0)
        assertEquals(0, norm.ms)
        norm.onRtt(50, sec)
        norm.reset()
        assertEquals(0, norm.ms)
        norm.onRtt(200, 2 * sec)
        assertEquals(200, norm.ms)
    }
}
