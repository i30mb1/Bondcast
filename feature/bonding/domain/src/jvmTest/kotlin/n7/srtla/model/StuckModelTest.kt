package n7.srtla.model

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Прогулка 20.12.2026: сеть свободна, а битрейт минутами стоит на дне. Кодер при 150 кбит/с выдавал мегабиты, темп отправки
 * считали от 150, буфер не опустошался, и из-за полного буфера битрейт не поднимали.
 */
class StuckModelTest {
    private val walk = listOf(StreetNet.cell(WalkTrace.stuck))

    /** Сотовая забилась, пришёл Wi-Fi. */
    private val wifiBack = listOf(
        LinkSpec("cell", 20, 15, queueMs = 60_000, kbps = { t -> if (t in 12.0..20.0) 250.0 else 3_000.0 }),
        LinkSpec("wifi", 3, 4, kbps = { 20_000.0 }, dead = { t -> t < 20.0 }),
    )

    @Test
    fun `прежний темп с непослушным кодером залипает как на прогулке`() {
        val old = runs("было", walk, WalkTrace.stuck.size, measuredInput = false) { PhoneEncoder.stubborn(it, WalkTrace.stuck.size) }
        assertTrue(old.all { it.stuckSec > 120 }, "модель не повторяет прогулку: ${old.map { it.stuckSec }}")
    }

    @Test
    fun `послушный кодер и темп по настоящему потоку не залипают`() {
        val new = runs("стало", walk, WalkTrace.stuck.size, measuredInput = true) { PhoneEncoder.obedient }
        assertTrue(new.all { it.stuckSec < 15 && it.videoPercent > 98 }, "залипло: ${new.map { it.stuckSec }}")
    }

    @Test
    fun `темп по настоящему потоку выручает и телефон без послушного кодера`() {
        val seconds = WalkTrace.stuck.size
        val old = runs("без CBR было", walk, seconds, measuredInput = false) { PhoneEncoder.stubborn(it, seconds) }
        val new = runs("без CBR стало", walk, seconds, measuredInput = true) { PhoneEncoder.stubborn(it, seconds) }
        assertTrue(new.sumOf { it.brokenSec } < old.sumOf { it.brokenSec } * 0.7)
        assertTrue(new.sumOf { it.videoKbps } > old.sumOf { it.videoKbps } * 3)
    }

    @Test
    fun `вернулся Wi-Fi и битрейт не стоит на дне`() {
        val old = runs("Wi-Fi было", wifiBack, 60, measuredInput = false) { PhoneEncoder.stubborn(it, 60) }
        val new = runs("Wi-Fi стало", wifiBack, 60, measuredInput = true) { PhoneEncoder.obedient }
        // восемь секунд сотовая не везла, ещё несколько расходится её очередь
        assertTrue(new.all { it.stuckSec < 20 }, "залипло: ${new.map { it.stuckSec }}")
        assertTrue(new.sumOf { it.stuckSec } < old.sumOf { it.stuckSec } * 0.6, "было ${old.map { it.stuckSec }} стало ${new.map { it.stuckSec }}")
    }

    private fun runs(name: String, links: List<LinkSpec>, seconds: Int, measuredInput: Boolean, encoder: (Int) -> PhoneEncoder) =
        (1..SEEDS).map { StreetSetup.run(links, it, seconds, encoder = encoder(it), measuredInput = measuredInput) }.also { all ->
            println("%-14s на дне %5.1f с видео %5.0f кбит/с битых %5.1f с".format(
                name, all.map { it.stuckSec }.average(), all.map { it.videoKbps.toDouble() }.average(), all.map { it.brokenSec }.average(),
            ))
        }

    private companion object {
        const val SEEDS = 8
    }
}
