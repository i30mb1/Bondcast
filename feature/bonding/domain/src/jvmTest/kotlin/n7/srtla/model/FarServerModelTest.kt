package n7.srtla.model

import n7.srtla.scheduler.WindowParams
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Далёкий сервер, спутник, смена вышки: задержка большая, а очереди нет. Буфер отправки там всегда не короче RTT, и
 * сравнивать его с четвертью секунды нельзя — битрейт навсегда вставал на минимум. «Было» — до правки 19.12.2026.
 */
class FarServerModelTest {
    private class Far(val videoKbps: Double, val brokenSec: Double, val targetKbps: Double)

    private fun runs(name: String, link: LinkSpec, seconds: Int = 90, latencyMs: Int = 1_000, bonding: Boolean = true): Far {
        val all = (1..SEEDS).toList().parallelStream().map { seed ->
            val config = StreetSetup.config.copy(latencyMs = latencyMs)
            BondModel(listOf(link), WindowParams(), seed, seconds, Camera(seed, seconds) { false }, config, bonding).run()
        }.toList()
        val far = Far(all.map { it.videoKbps }.average(), all.map { it.brokenSec }.average(), all.map { it.targetKbps }.average())
        println("%-24s видео %5.0f кбит/с битых %4.1f с задано %5.0f".format(name, far.videoKbps, far.brokenSec, far.targetKbps))
        return far
    }

    private fun link(rttMs: Int, loss: Double = 0.0, detourMs: (Double) -> Int = { 0 }) =
        LinkSpec("cell", rttMs / 2, 25, loss, 30_000, kbps = { 8_000.0 }, detourMs = detourMs)

    /** Было: 995 кбит/с на всех трёх. */
    @Test
    fun `rtt от полсекунды не держит битрейт внизу`() {
        for (rtt in listOf(500, 600, 900)) {
            val far = runs("rtt $rtt", link(rtt, loss = 0.001))
            assertTrue(far.videoKbps > 4_500 && far.brokenSec < 3, "rtt $rtt: ${far.videoKbps} кбит/с, битых ${far.brokenSec} с")
        }
    }

    /** Было: 973. Срок на повтор здесь уже вышел, но пока ничего не теряется, беречься не от чего. */
    @Test
    fun `rtt больше срока без потерь не держит битрейт внизу`() {
        val far = runs("rtt 1400", link(1_400))
        assertTrue(far.videoKbps > 2_000 && far.brokenSec < 1, "${far.videoKbps} кбит/с, битых ${far.brokenSec} с")
    }

    /** Было: 996 кбит/с. */
    @Test
    fun `обычный SRT без бондинга ведёт себя так же`() {
        val far = runs("SRT rtt 600", link(600, loss = 0.001), bonding = false)
        assertTrue(far.videoKbps > 4_500 && far.brokenSec < 3, "${far.videoKbps} кбит/с, битых ${far.brokenSec} с")
    }

    /** Было: 2399 кбит/с: после смены пути битрейт падал на минимум и там оставался. */
    @Test
    fun `путь стал длиннее посреди эфира`() {
        for (bonding in listOf(true, false)) {
            val far = runs("60 в 800", link(60) { if (it > 40) 370 else 0 }, seconds = 120, bonding = bonding)
            assertTrue(far.videoKbps > 4_400 && far.brokenSec < 1, "${far.videoKbps} кбит/с, битых ${far.brokenSec} с")
        }
    }

    /** Срок берём из настройки: с задержкой 4 с повтор на rtt 1400 успевает, и битрейт полный. */
    @Test
    fun `большая задержка в настройках даёт дальнему серверу полный битрейт`() {
        for (latency in listOf(2_500, 4_000)) {
            val far = runs("rtt 1400 задержка $latency", link(1_400, loss = 0.001), latencyMs = latency)
            assertTrue(far.videoKbps > 4_300 && far.brokenSec < 4, "$latency: ${far.videoKbps} кбит/с, битых ${far.brokenSec} с")
        }
    }

    private companion object {
        const val SEEDS = 20
    }
}
