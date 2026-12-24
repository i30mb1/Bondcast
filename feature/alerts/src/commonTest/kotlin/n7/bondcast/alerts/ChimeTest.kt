package n7.bondcast.alerts

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChimeTest {

    private val samples = chime().let { bytes -> List(bytes.size / 2) { (bytes[it * 2].toInt() and 0xFF) or (bytes[it * 2 + 1].toInt() shl 8) } }

    @Test
    fun `длина и громкость`() {
        assertEquals(CHIME_MS * 48, samples.size.toLong())
        assertTrue(samples.maxOf { abs(it) } in 25_000..26_100)
    }

    @Test
    fun `без щелчка в начале и в конце`() {
        assertTrue(abs(samples.first()) < 200)
        assertTrue(samples.takeLast(48).all { abs(it) < 200 })
        // и посередине: соседние отсчёты такой высоты далеко не прыгают
        assertTrue(samples.zipWithNext().all { (a, b) -> abs(a - b) < 12_000 })
    }
}
