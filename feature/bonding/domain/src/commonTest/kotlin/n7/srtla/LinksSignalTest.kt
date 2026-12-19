package n7.srtla

import n7.srtla.abr.LinkLoad
import n7.srtla.abr.LinksSignal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinksSignalTest {

    private val wifi = LinkLoad(1, alive = true, kbps = 3_000, queueMs = 10)
    private val cell = LinkLoad(2, alive = true, kbps = 1_000, queueMs = 10)

    @Test
    fun goneLinkTakesItsShareOnce() {
        val signal = LinksSignal()
        signal.update(listOf(wifi, cell))
        assertEquals(0.0, signal.lostShare)
        signal.update(listOf(wifi.copy(alive = false), cell))
        assertEquals(0.75, signal.lostShare)
        signal.update(listOf(wifi.copy(alive = false), cell))
        assertEquals(0.0, signal.lostShare)
    }

    @Test
    fun shareIsNotUnderstatedByLastSecondOfDyingLink() {
        val signal = LinksSignal()
        signal.update(listOf(wifi, cell))
        // линк уже умирает, свежий замер скорости вдвое ниже
        signal.update(listOf(wifi.copy(kbps = 1_500), cell))
        signal.update(listOf(cell))
        assertTrue(signal.lostShare > 0.7, "${signal.lostShare}")
    }

    @Test
    fun lastLinkGoneIsNotAShare() {
        val signal = LinksSignal()
        signal.update(listOf(wifi))
        signal.update(listOf(wifi.copy(alive = false)))
        assertEquals(0.0, signal.lostShare)
    }

    @Test
    fun `придержанное копится и с уходом линка не убывает`() {
        val signal = LinksSignal()
        signal.update(listOf(wifi.copy(held = 5), cell.copy(held = 100)))
        signal.update(listOf(wifi.copy(held = 7), cell.copy(held = 140)))
        assertEquals(147, signal.heldTotal)
        signal.update(listOf(wifi.copy(held = 7)))
        assertEquals(147, signal.heldTotal)
        // линк вернулся с новым счётчиком
        signal.update(listOf(wifi.copy(held = 7), cell.copy(held = 3)))
        assertEquals(150, signal.heldTotal)
    }

    @Test
    fun queueIsWeightedByFlow() {
        val signal = LinksSignal()
        signal.update(listOf(wifi.copy(queueMs = 200), cell.copy(queueMs = 0)))
        assertEquals(150, signal.queueMs)
        // почти пустой линк с длинной очередью — ещё не перегрузка
        signal.update(listOf(wifi.copy(queueMs = 0), cell.copy(kbps = 100, queueMs = 900)))
        assertTrue(signal.queueMs < 40, "${signal.queueMs}")
    }
}
