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

    /** 22.12.2026, 13:38:44: в запасную попало 88 кбит/с, её старая очередь дала в среднем 376 мс, и битрейт упал с 4137 до 1056. */
    @Test
    fun `очередь запасной не в счёт пока рабочая свободна`() {
        val signal = LinksSignal()
        signal.update(listOf(wifi.copy(kbps = 3_456, queueMs = 4), cell.copy(kbps = 88, queueMs = 14_968, spare = true)))
        assertEquals(4, signal.queueMs)
        // 13:45:54, наоборот: запас — Wi-Fi, а поток несёт сотовая
        signal.update(listOf(wifi.copy(kbps = 141, queueMs = 5_087, spare = true), cell.copy(kbps = 5_179, queueMs = 42)))
        assertEquals(42, signal.queueMs)
    }

    @Test
    fun `очередь запасной в счёт когда рабочая не справляется`() {
        val signal = LinksSignal()
        val spare = cell.copy(kbps = 1_000, queueMs = 1_000, spare = true)
        signal.update(listOf(wifi.copy(kbps = 1_000, queueMs = 600), spare))
        assertEquals(800, signal.queueMs)
        // только что ушла в запас, а до того несла почти всё: перегрузка настоящая
        signal.update(listOf(wifi.copy(kbps = 1_000, queueMs = 0), spare))
        assertEquals(500, signal.queueMs)
        // рабочая пропала или сама стоит на нуле
        signal.update(listOf(wifi.copy(alive = false), spare))
        assertEquals(1_000, signal.queueMs)
        signal.update(listOf(spare))
        assertEquals(1_000, signal.queueMs)
    }
}
