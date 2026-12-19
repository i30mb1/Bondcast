package n7.srtla.model

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Бондинг с автобитрейтом в сетях настоящей прогулки 19.12.2026 и в случайных. Рядом с порогами — что выходило
 * до правок: пороги стоят с запасом, ловят возврат поломки, а не каждый процент. Числа прогонов — в отчёте теста.
 */
class WalkModelTest {

    private class Runs(val name: String, val all: List<ModelResult>) {
        fun mean(of: (ModelResult) -> Number) = all.map { of(it).toDouble() }.average()
        val video = mean { it.videoKbps }
        val videoPercent = mean { it.videoPercent }
        val audio = mean { it.audioPercent }
        val broken = mean { it.brokenSec }
        val queue = mean { it.maxQueueMs }
        val target = mean { it.targetKbps }

        override fun toString() =
            "%-22s видео %5.0f кбит/с (%5.1f %%) звук %5.1f %% битых %6.1f с очередь ср. %5.0f макс. %5d мс задано %4.0f снижений %3.0f".format(
                name, video, videoPercent, audio, broken, queue, all.maxOf { it.maxQueueMs }, target, mean { it.cuts },
            )

        fun check(video: Int, audio: Int, broken: Int, queue: Int = Int.MAX_VALUE) {
            assertTrue(this.video >= video && this.audio >= audio && this.broken <= broken && this.queue <= queue, "$this")
        }
    }

    private fun runs(name: String, count: Int, run: (seed: Int) -> ModelResult) =
        Runs(name, (1..count).toList().parallelStream().map(run).toList()).also(::println)

    private fun walk(name: String, trace: IntArray, dark: (Double) -> Boolean = { false }) =
        runs(name, 8) { StreetSetup.run(listOf(StreetNet.cell(trace)), it, trace.size, dark) }

    private fun street(vararg meanKbps: Int) = runs("улица ${meanKbps.joinToString(" и ")}", 40) { seed ->
        val links = meanKbps.mapIndexed { i, kbps -> StreetNet.cell(seed + i * 100, 120, kbps.toDouble()) }
        StreetSetup.run(links, seed, 120, StreetNet.dark(seed, 120))
    }

    private fun flat(kbps: Int) = runs("ровная $kbps", 20) { StreetSetup.run(listOf(StreetNet.cell(IntArray(120) { kbps })), it, 120) }

    /** Было: видео 584, звук 58 %, битых 247 с из 571, очередь 49 с. */
    @Test
    fun `прогулка со слабой сотовой`() = walk("прогулка слабая", WalkTrace.deep) { it in 50.0..219.0 }.check(660, 85, 100, 40_000)

    /** Было: видео 3790, звук 99,6 %. */
    @Test
    fun `прогулка с хорошей сотовой`() = walk("прогулка быстрая", WalkTrace.busy).check(3_350, 99, 5, 2_000)

    /** Было: очередь до 2,7 с, битых 4,4 с. */
    @Test
    fun `камеру открыли после темноты`() = walk("прогулка камера", WalkTrace.edge) { it < 32 || it > 58 }.check(500, 98, 4, 2_000)

    /** Было: 93, 568, 1316 и 2190 кбит/с; звук 12, 44, 70 и 79 %; битых 105, 71, 40 и 29 с. */
    @Test
    fun `случайные сотовые`() {
        street(800).check(280, 54, 60)
        street(1_500).check(680, 68, 42)
        street(3_000).check(1_130, 78, 31)
        street(6_000).check(1_880, 84, 26)
    }

    /** Было: 1575 и 1743 кбит/с; звук 90 и 85 %; битых 23 и 29 с. */
    @Test
    fun `две случайные сотовые`() {
        street(2_000, 2_000).check(1_350, 93, 14)
        street(5_000, 700).check(1_500, 91, 18)
    }

    /** Хорошей сети правки мешать не должны. Было: 4828, 4568 и 1723 кбит/с, всё дошло. */
    @Test
    fun `ровной сети хватает`() {
        flat(12_000).check(4_700, 100, 0, 100)
        flat(5_000).check(4_350, 100, 0, 800)
        flat(2_000).check(1_600, 100, 0, 800)
    }

    /** Было: 4141. Подтверждения, пришедшие разом после дыры, принимали за перебор кодера и снижали глубже, чем надо. */
    @Test
    fun `потери без очереди не роняют битрейт`() =
        runs("потери 7 %", 40) { StreetSetup.run(listOf(LinkSpec("cell", 40, 20, 0.07, 30_000, kbps = { 12_000.0 })), it, 120) }
            .check(4_300, 99, 1)

    /** Сеть меньше минимума. Было: звука не доходило вовсе, очередь росла до минуты. */
    @Test
    fun `сети меньше минимума хватает на звук`() {
        flat(600).check(300, 92, 12, 4_000)
        flat(900).check(540, 97, 4, 3_000)
    }

    /** Было: 4786 кбит/с. На прогулке одна заминка на секунду уронила битрейт с 4056 до 800 почти на минуту. */
    @Test
    fun `рывок на секунду не рушит качество`() {
        val jerks = runs("рывок 1 с", 20) { seed ->
            val link = LinkSpec("cell", 20, 15, queueMs = 60_000, kbps = { if (it % 15 in 10.0..11.0) 0.0 else 8_000.0 })
            StreetSetup.run(listOf(link), seed, 120)
        }
        jerks.check(4_200, 99, 1, 1_500)
    }
}
