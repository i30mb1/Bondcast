package n7.srtla

import n7.srtla.scheduler.QueueDelay
import kotlin.test.Test
import kotlin.test.assertTrue

/** Очередь линка глазами автобитрейта: на низком битрейте ответы редкие, а ожившую сеть надо увидеть сразу. */
class QueueDelayTest {
    private val delay = QueueDelay()
    private var nowMs = 1_000L
    private val ms get() = delay.nanos / 1_000_000

    private fun answers(count: Int, everyMs: Long, delayMs: Long) = repeat(count) {
        nowMs += everyMs
        delay.add(delayMs * 1_000_000, nowMs * 1_000_000)
    }

    /** Было: очередь в 6 с помнилась ещё 8 с, и всё это время битрейт стоял на 150. */
    @Test
    fun `редкие ответы очередь не растягивают`() {
        answers(20, everyMs = 500, delayMs = 6_000)
        answers(2, everyMs = 500, delayMs = 60)
        assertTrue(ms < 100, "$ms мс")
    }

    @Test
    fun `частые ответы сглаживаем как раньше`() {
        answers(40, everyMs = 25, delayMs = 200)
        answers(1, everyMs = 25, delayMs = 60)
        assertTrue(ms in 160..170, "$ms мс")
    }

    @Test
    fun `один поздний ответ ещё не очередь`() {
        answers(20, everyMs = 500, delayMs = 60)
        answers(1, everyMs = 500, delayMs = 260)
        assertTrue(ms <= 110, "$ms мс")
    }
}
