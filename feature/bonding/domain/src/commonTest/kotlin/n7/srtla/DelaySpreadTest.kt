package n7.srtla

import n7.srtla.scheduler.DelaySpread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DelaySpreadTest {
    private val spread = DelaySpread()
    private val random = Random(1)
    private var nowMs = 1_000L
    private var floorMs = Long.MAX_VALUE

    /** Ответ каждые 25 мс, как при 4 Мбит/с. */
    private fun answers(seconds: Int, delayMs: (Double) -> Double) {
        val from = nowMs
        repeat(seconds * 40) {
            nowMs += 25
            val delay = delayMs((nowMs - from) / 1_000.0).toLong()
            floorMs = minOf(floorMs, delay)
            spread.add(delay * 1_000_000, nowMs * 1_000_000)
        }
    }

    private fun usualMs() = spread.nanos(floorMs * 1_000_000) / 1_000_000
    private fun calmMs() = spread.calmNanos(floorMs * 1_000_000) / 1_000_000

    @Test
    fun `дрожание сети видно через две секунды`() {
        answers(1) { 50 + random.nextDouble() * 100 }
        assertEquals(0, usualMs())
        answers(2) { 50 + random.nextDouble() * 100 }
        assertTrue(usualMs() in 35..60, "${usualMs()}")
        assertEquals(0, calmMs())
        answers(6) { 50 + random.nextDouble() * 100 }
        assertTrue(calmMs() in 30..60, "${calmMs()}")
    }

    @Test
    fun `ровная сеть разброса не имеет`() {
        answers(20) { 50.0 }
        assertEquals(0, usualMs())
    }

    @Test
    fun `очередь растёт шесть секунд а обычный разброс прежний`() {
        answers(16) { 50 + random.nextDouble() * 40 }
        val usual = usualMs()
        answers(6) { 50 + random.nextDouble() * 40 + it * 200 }
        assertTrue(usualMs() <= usual + 5, "было $usual, стало ${usualMs()}")
        answers(8) { 1_250.0 }
        // обычное уже ушло вслед за очередью, поэтому у порога есть потолок, а автобитрейту дают самую спокойную секунду
        assertTrue(usualMs() > 1_000)
        assertTrue(calmMs() <= usual + 5, "${calmMs()}")
    }

    @Test
    fun `после сброса линка разброс учится заново`() {
        answers(5) { 50 + random.nextDouble() * 100 }
        spread.reset()
        assertEquals(0, usualMs())
        assertEquals(0, calmMs())
    }
}
