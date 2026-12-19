package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** Замеры идут раз в 200 мс, как в контроллере. */
class KeyFrameAfterLossTest {

    private val time = TestTimeSource()
    private val rule = KeyFrameAfterLoss(time)

    /** @return на каких по счёту замерах попросили ключевой кадр. */
    private fun feed(vararg samples: Pair<Int, Int>): List<Int> = samples.withIndex().mapNotNull { (i, sample) ->
        time += 200.milliseconds
        i.takeIf { rule.onStats(dropTotal = sample.first, sndBufferMs = sample.second) }
    }

    @Test
    fun `без потерь не просим`() {
        assertEquals(emptyList(), feed(0 to 50, 0 to 1200, 0 to 50, 0 to 50))
    }

    @Test
    fun `просим один раз когда очередь похудела вдвое`() {
        assertEquals(
            listOf(5),
            feed(0 to 50, 0 to 1400, 80 to 1500, 80 to 1300, 80 to 900, 80 to 700, 80 to 300, 80 to 50),
        )
    }

    @Test
    fun `пока сеть забита не просим`() {
        val jam = Array(50) { i -> i * 20 to 1500 - i % 3 * 200 }
        assertEquals(emptyList(), feed(0 to 50, *jam))
    }

    @Test
    fun `очередь не худеет а расписание уже сработало`() {
        assertEquals(emptyList(), feed(0 to 50, 80 to 1500, *Array(12) { 80 to 1200 }, 80 to 100))
    }

    @Test
    fun `потери подряд дают не больше кадра в секунду`() {
        val asked = feed(0 to 50, *Array(100) { i -> i / 2 * 10 to if (i % 2 == 0) 1000 else 100 })
        assertTrue(asked.size in 10..20, "$asked")
        assertTrue(asked.zipWithNext { a, b -> b - a }.all { it >= 5 }, "$asked")
    }

    @Test
    fun `мелкая потеря на здоровой сети чинится сразу`() {
        assertEquals(listOf(2), feed(0 to 60, 4 to 90, 4 to 80))
    }

    @Test
    fun `новое соединение считает с нуля`() {
        feed(0 to 50, 80 to 1500)
        rule.reset()
        assertEquals(emptyList(), feed(0 to 10, 0 to 10))
        rule.reset()
        // первый замер мог уже застать выброшенное — сравнивать его не с чем
        assertEquals(emptyList(), feed(30 to 10, 30 to 10))
    }
}
