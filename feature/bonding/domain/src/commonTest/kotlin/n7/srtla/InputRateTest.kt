package n7.srtla

import n7.srtla.abr.InputRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InputRateTest {
    private val input = InputRate()
    private var total = 0L
    private var nanos = 1L

    private fun run(kbps: Int, seconds: Int) = repeat(seconds * 5) {
        total += kbps * 25L
        nanos += 200_000_000L
        input.onTotal(total, nanos)
    }

    @Test
    fun `показывает настоящий поток`() {
        run(2_800, 4)
        assertTrue(input.kbps in 2_750..2_850, "${input.kbps}")
    }

    @Test
    fun `рост виден через секунду а спад через две`() {
        run(500, 4)
        run(3_000, 1)
        assertTrue(input.kbps > 2_900, "${input.kbps}")
        run(500, 1)
        assertTrue(input.kbps > 1_000, "${input.kbps}")
        run(500, 2)
        assertTrue(input.kbps in 450..550, "${input.kbps}")
    }

    @Test
    fun `начало эфира не похоже на залп`() {
        input.onTotal(0, 1)
        input.onTotal(50_000, 50_000_000)
        assertTrue(input.kbps < 500, "${input.kbps}")
    }

    @Test
    fun `новое соединение начинает счёт заново`() {
        run(3_000, 4)
        total = 0
        nanos += 200_000_000L
        input.onTotal(0, nanos)
        assertEquals(0, input.kbps)
        run(1_000, 3)
        assertTrue(input.kbps in 950..1_050, "${input.kbps}")
    }
}
