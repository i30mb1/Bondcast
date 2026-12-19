package n7.srtla.model

import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** Сети много раз меняются местами: главной каждый раз становится та, что только что стояла в запасе. */
class RoleSwapModelTest {

    @Test
    fun `сети меняются местами по часам`() {
        for ((period, low) in listOf(7.0 to 200.0, 11.0 to 300.0, 15.0 to 200.0, 15.0 to 300.0)) {
            val pair = compare("смена $period с слабая $low") { seed ->
                fun wifiTurn(at: Double) = ((at + seed * 0.7) / period).toInt() % 2 == 0
                listOf(wifi({ if (wifiTurn(it)) 20_000.0 else low }), cell { if (wifiTurn(it)) low else 5_000.0 })
            }
            pair.check(watched = 1.1)
            val (was, now) = pair.mean { it.brokenSec }
            // меньше секунды за прогон — уже случайность, и без запаса столько бывает с тех пор, как опоздавшее придерживаем
            assertTrue(now <= maxOf(was / 2, 1.0), "${pair.name}: битой картинки $now с, было $was")
        }
    }

    @Test
    fun `сети меняются местами когда попало`() {
        val pair = compare("случайная смена") { seed -> walk(seed) }
        // «было» — планировщик без запаса, но с той же защитой от заторов: она помогает и ему, поэтому разрыв меньше
        pair.check(watched = 1.15)
        val (was, now) = pair.mean { it.brokenSec }
        assertTrue(now <= maxOf(was / 2, 1.0), "битой картинки $now с, было $was")
    }

    /** Меняются через 4–25 с; слабая 60–600, сильная 2000–10000 кбит/с, каждый раз заново. */
    private fun walk(seed: Int): List<LinkSpec> {
        val random = Random(seed * 104_729)
        val swaps = generateSequence(6.0) { it + 4 + random.nextDouble() * 21 }.takeWhile { it < 100 }.toList()
        val low = DoubleArray(80) { exp(ln(60.0) + random.nextDouble() * ln(10.0)) }
        val high = DoubleArray(80) { 2_000 + random.nextDouble() * 8_000 }
        fun speed(side: Int): (Double) -> Double = { at ->
            val turn = swaps.count { it <= at }
            (if (turn % 2 == side) high else low)[turn * 2 + side]
        }
        return listOf(wifi(speed(0)), cell(kbps = speed(1)))
    }
}
