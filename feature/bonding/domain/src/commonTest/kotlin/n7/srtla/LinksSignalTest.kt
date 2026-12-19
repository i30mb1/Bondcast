package n7.srtla

import n7.srtla.abr.LinkLoad
import n7.srtla.abr.LinksSignal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun `свободная сеть рядом с забитой видна`() {
        val signal = LinksSignal()
        signal.update(listOf(wifi.copy(queueMs = 900), cell.copy(queueMs = 20)))
        assertTrue(signal.freeLink)
        signal.update(listOf(wifi.copy(queueMs = 900), cell.copy(queueMs = 400)))
        assertFalse(signal.freeLink)
        // одна сеть свободной соседкой самой себе не бывает
        signal.update(listOf(wifi.copy(queueMs = 0)))
        assertFalse(signal.freeLink)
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
