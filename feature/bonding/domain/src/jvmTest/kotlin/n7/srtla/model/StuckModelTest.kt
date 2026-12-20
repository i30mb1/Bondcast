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

    /** Вышли из дома в том же соединении: Wi-Fi с RTT в единицы мс пропал, а осталась сотовая с [delayMs] в одну сторону. */
    private fun leftHome(delayMs: Int, cellKbps: (Double) -> Double) = listOf(
        LinkSpec("cell", delayMs, 15, queueMs = 60_000, kbps = cellKbps, dead = { t -> t < 13.0 }),
        LinkSpec("wifi", 3, 4, kbps = { 20_000.0 }, dead = { t -> t > 15.0 }),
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

    /** Было: сотовая с RTT от 70 мс после домашних десяти казалась забитой, и битрейт стоял на дне до конца, 102 с из 120. */
    @Test
    fun `после домашнего Wi-Fi сотовая не кажется забитой`() {
        for (delayMs in listOf(20, 30, 45, 80, 150)) {
            val links = leftHome(delayMs) { t -> if (t in 15.0..25.0) 300.0 else 3_000.0 }
            val all = runs("из дома $delayMs мс", links, 120, measuredInput = true) { PhoneEncoder.obedient }
            // десять секунд сотовая не везла, остальное — уходит её очередь
            assertTrue(all.all { it.stuckSec < 25 && it.audioPercent > 80 }, "$delayMs мс: ${all.map { it.stuckSec }} ${all.map { it.audioPercent }}")
        }
    }

    @Test
    fun `прогулка сразу после домашнего Wi-Fi не залипает`() {
        val seconds = WalkTrace.stuck.size + HOME_SEC
        for (delayMs in listOf(30, 45)) {
            val links = leftHome(delayMs) { t -> WalkTrace.stuck[(t.toInt() - HOME_SEC).coerceIn(WalkTrace.stuck.indices)].toDouble() }
            val all = runs("дом и прогулка $delayMs мс", links, seconds, measuredInput = true) { PhoneEncoder.obedient }
            assertTrue(all.all { it.stuckSec < 20 && it.audioPercent > 95 }, "$delayMs мс: ${all.map { it.stuckSec }} ${all.map { it.audioPercent }}")
        }
    }

    private fun runs(name: String, links: List<LinkSpec>, seconds: Int, measuredInput: Boolean, encoder: (Int) -> PhoneEncoder) =
        (1..SEEDS).map { StreetSetup.run(links, it, seconds, encoder = encoder(it), measuredInput = measuredInput) }.also { all ->
            println("%-24s на дне %5.1f с видео %5.0f кбит/с битых %5.1f с звук %5.1f %%".format(
                name, all.map { it.stuckSec }.average(), all.map { it.videoKbps.toDouble() }.average(), all.map { it.brokenSec }.average(),
                all.map { it.audioPercent }.average(),
            ))
        }

    private companion object {
        const val SEEDS = 8
        const val HOME_SEC = 15
    }
}
