package n7.srtla.model

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/** Начало эфира в разных местах 3G из [WalkTrace.threeG]: с обычных 1500 кбит/с и с 800, как после обрыва на слабой сети. */
class WeakStartModelTest {
    private class Sum(runs: List<VoiceResult>) {
        val audio = runs.map { it.audio }.average()
        val queueMs = runs.map { it.queueMs }.average()
        val frozenSec = runs.map { it.frozen }.average() * SECONDS / 100
        val kbps = runs.map { it.video }.average()
        override fun toString() = "звук %.1f%%, очередь %.0f мс, стоит %.1f с, %.0f кбит/с".format(audio, queueMs, frozenSec, kbps)
    }

    private fun sum(startKbps: Int, encoder: String, trace: IntArray = WalkTrace.threeG): Sum {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (0 until trace.size - SECONDS step 15).filter { at -> trace.copyOfRange(at, at + 3).all { it >= 30 } }.flatMap { at ->
                val net = VoiceStudy.Net(SECONDS, { listOf(StreetNet.cell(trace.copyOfRange(at, at + SECONDS))) })
                (1..SEEDS).map { seed ->
                    pool.submit(Callable { CeilingStudy.run(net, CeilingStudy.encoders.getValue(encoder), 8_000, startKbps, seed, CeilingStudy.rigOf(encoder)) })
                }
            }
            return Sum(runs.map { it.get() }).also { println("$encoder с $startKbps: $it") }
        } finally {
            pool.shutdown()
        }
    }

    /** С 1500: звук 60 и 40 %, очередь 1331 и 2383 мс, картинка стоит 11 и 13 с из 17. */
    @Test
    fun `на слабой сети с 800 голос доходит раньше`() {
        for (encoder in listOf("послушный", "iPhone")) {
            val usual = sum(1_500, encoder)
            val weak = sum(800, encoder)
            assertTrue(weak.audio > usual.audio + 8 && weak.queueMs < usual.queueMs * 0.75 && weak.frozenSec < usual.frozenSec - 1, "$encoder: $usual → $weak")
            assertTrue(weak.kbps > usual.kbps, "$encoder: $usual → $weak")
        }
    }

    /** Сеть, в которой доходили крохи: её секунды раньше слабостью не считали и начинали с 1500. */
    @Test
    fun `на почти мёртвой сети с 800 голос доходит чаще`() {
        for (encoder in listOf("послушный", "iPhone")) {
            val usual = sum(1_500, encoder, WalkTrace.choked)
            val weak = sum(800, encoder, WalkTrace.choked)
            assertTrue(weak.audio > usual.audio + 3, "$encoder: $usual → $weak")
        }
    }

    private companion object {
        const val SECONDS = 17
        const val SEEDS = 8
    }
}
