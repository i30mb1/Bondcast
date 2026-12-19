package n7.srtla.model

import n7.srtla.scheduler.WindowParams
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertTrue

/** Задержка главной сети дрожит, как у обычной сотовой. Дрожание — не очередь, но и очередь за ним не спрятать. */
class JitterModelTest {

    /** Сколько доходит, когда отставшей сети нет вовсе: лучше этого запас сделать не может. */
    private fun alone(main: LinkSpec) = (1..3).map { BondModel(listOf(main), WindowParams(), it).run().watchedKbps }.average()

    @Test
    fun `главная дрожит а отставшая сеть всё равно в запасе`() {
        for (jitter in listOf(60, 100, 150)) {
            for (main in listOf(wifi(jitterMs = jitter), cell(60, jitter, loss = 0.005) { 8_000.0 })) {
                val pair = compare("${main.name} дрожит $jitter и 50") { listOf(main, cell { 50.0 }) }
                pair.check(watched = 1.5)
                val (_, kbps) = pair.mean { it.watchedKbps }
                val best = alone(main)
                assertTrue(kbps > best * 0.65, "${pair.name}: доходит $kbps, без отставшей $best")
                assertTrue(pair.after.all { it.sparePercent[1] > 85 }, "${pair.name}: ${pair.after}")
            }
        }
    }

    @Test
    fun `от сети на 300 при дрожащей главной не хуже прежнего`() {
        for (jitter in listOf(60, 100, 150)) compare("дрожит $jitter и 300") { listOf(wifi(jitterMs = jitter), cell { 300.0 }) }.check()
    }

    @Test
    fun `у дрожащей главной очередь растёт и запасная успевает`() {
        for (jitter in listOf(60, 100, 150)) {
            val pair = compare("дрожит $jitter и тает") { seed ->
                val from = 40 + seed * 0.4
                listOf(
                    wifi({ if (it < from) 20_000.0 else maxOf(300.0, 6_000 * exp(-(it - from) / 7)) }, jitterMs = jitter),
                    cell { if (it < 35) 60.0 else 3_000.0 },
                )
            }
            // было 1,5: без запаса тоже стало лучше, очередь линка теперь забывается сразу. С запасом числа прежние
            pair.check(watched = 1.3)
            assertTrue(pair.mean { it.watchedKbps }.second > 2_600, "${pair.name}: ${pair.after}")
            assertTrue(pair.after.all { it.missed <= 10 }, "${pair.name}: ${pair.after}")
        }
    }

    @Test
    fun `дрожат обе и обе нужны`() {
        for (jitter in listOf(60, 100, 150)) {
            compare("обе дрожат $jitter") { listOf(wifi({ 2_500.0 }, jitterMs = jitter), cell(jitterMs = jitter) { 2_000.0 }) }.check()
        }
    }
}
