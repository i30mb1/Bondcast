package n7.srtla.model

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Хорошая сотовая, которая замирает и ничего не теряет. Придерживать опоздавшее здесь нельзя: опоздавшим сразу
 * становится всё, и битых секунд выходило больше, чем без заботы. Пороги — по прежней версии, она справлялась.
 */
class StallModelTest {

    private fun check(stallSec: Double, video: Int, broken: Double) {
        val all = (1..24).toList().parallelStream().map { seed ->
            // заминка раз в 12 с и каждый раз в новом месте относительно ключевых кадров
            val shift = seed % 12 / 4.0
            val link = LinkSpec("cell", 30, 20, 0.001, 60_000, kbps = { if ((it - 8 - shift).mod(12.0) < stallSec) 0.0 else 8_000.0 })
            StreetSetup.run(listOf(link), seed, 120)
        }.toList()
        val kbps = all.map { it.videoKbps }.average()
        val bad = all.map { it.brokenSec }.average()
        println("замирает на %.1f с: видео %.0f кбит/с битых %.2f с снижений %.1f".format(stallSec, kbps, bad, all.map { it.cuts }.average()))
        assertTrue(kbps >= video && bad <= broken, "$stallSec с: $kbps кбит/с, битых $bad с")
    }

    @Test
    fun `заминка до секунды почти не видна`() = check(0.8, 4_500, 1.0)

    @Test
    fun `заминка почти на полторы секунды`() = check(1.4, 4_000, 8.0)

    @Test
    fun `заминка на две секунды`() = check(2.0, 3_000, 25.0)
}
