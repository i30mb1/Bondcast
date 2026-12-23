package n7.srtla.model

import n7.srtla.abr.LadderGap
import n7.srtla.abr.ResolutionLadder
import n7.srtla.abr.ResolutionLadderImpl
import n7.srtla.abr.LadderTiming
import n7.srtla.abr.resolutionLadder
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Лестница разрешений на сетях настоящих прогулок: сколько раз кадр меняется, сколько секунд на каждой ступени и что видит
 * зритель — VMAF NEG по замеру на кодере телефона ([ViewerNeg]), в среднем по трём сценам. Рядом — как было без лестницы и
 * другие пороги. Кодер — CBR с дном по размеру кадра ([LadderEncoder]): 1080p на ходу ниже 350 не сжимает.
 */
class LadderModelTest {

    private class Walk(val name: String, val trace: IntArray, val dark: (Double) -> Boolean = { false })

    /**
     * @param neg NEG у зрителя в среднем, пока камера открыта
     * @param score то же, но секунды с битой картинкой — ноль: по отдельности NEG не видит, что 1080p у дна сеть не пронесёт
     */
    private class Run(val result: ModelResult, val switches: Int, val fullSwitches: Int, val seconds: Map<Int, Double>, val neg: Double, val score: Double, val scenes: List<Double>)

    private class Runs(val walk: String, val variant: String, val all: List<Run>) {
        fun mean(of: (Run) -> Number) = all.map { of(it).toDouble() }.average()
        val neg = mean { it.neg }
        val score = mean { it.score }
        val scenes = (0..2).map { i -> mean { it.scenes[i] } }
        val switches = mean { it.switches }
        val fullSwitches = mean { it.fullSwitches }
        val audio = mean { it.result.audioPercent }
        val broken = mean { it.result.brokenSec }
        val video = mean { it.result.videoKbps }
        fun at(height: Int) = mean { it.seconds[height] ?: 0.0 }

        override fun toString() =
            "%-19s %-20s итог %5.1f NEG %5.1f (B %4.1f C %4.1f A %4.1f) смен %4.1f (1080↔720 %4.1f) секунд 1080/720/540 %4.0f/%4.0f/%4.0f видео %4.0f звук %5.1f %% битых %5.1f с".format(
                walk, variant, score, neg, scenes[0], scenes[1], scenes[2], switches, fullSwitches, at(1_080), at(720), at(540), video, audio, broken,
            )
    }

    private val walks = listOf(
        Walk("прогулка слабая", WalkTrace.deep) { it in 50.0..219.0 },
        Walk("прогулка быстрая", WalkTrace.busy),
        Walk("прогулка камера", WalkTrace.edge) { it < 32 || it > 58 },
        Walk("прогулка застрявшая", WalkTrace.stuck),
        Walk("прогулка с пилой", WalkTrace.saw),
        Walk("прогулка 3G", WalkTrace.threeG),
    )

    private fun run(walk: Walk, seed: Int, ladder: ResolutionLadder?): Run {
        var height = FULL
        var switches = 0
        var fullSwitches = 0
        val seconds = HashMap<Int, Double>()
        var negSum = 0.0
        val sceneSum = DoubleArray(3)
        var negCount = 0
        val encoder = LadderEncoder { height }
        val result = StreetSetup.run(
            listOf(StreetNet.cell(walk.trace)), seed, walk.trace.size, walk.dark, encoder = encoder,
            onDecision = { second, target, queue ->
                val next = ladder?.onSample((second * 1e9).toLong(), target, queue) ?: FULL
                if (next != height) {
                    switches++
                    if (max(next, height) == FULL) fullSwitches++
                    height = next
                }
                seconds[height] = (seconds[height] ?: 0.0) + SAMPLE_SEC
                // камера закрыта — смотреть нечего
                if (!walk.dark(second)) {
                    val kbps = encoder.mean(target, height)
                    negSum += ViewerNeg.mean(height, kbps)
                    listOf("B", "C", "A").forEachIndexed { i, scene -> sceneSum[i] += ViewerNeg.of(scene, height, kbps) }
                    negCount++
                }
            },
        )
        val neg = negSum / negCount
        val visible = negCount * SAMPLE_SEC
        return Run(result, switches, fullSwitches, seconds, neg, neg * (1 - result.brokenSec / visible).coerceAtLeast(0.0), sceneSum.map { it / negCount })
    }

    private fun runs(walk: Walk, variant: String, ladder: () -> ResolutionLadder?) =
        Runs(walk.name, variant, (1..SEEDS).toList().parallelStream().map { run(walk, it, ladder()) }.toList()).also(::println)

    private fun ladder(vararg gaps: LadderGap, timing: LadderTiming = LadderTiming()): () -> ResolutionLadder =
        { ResolutionLadderImpl(gaps.toList(), timing) }

    private val auto = LadderGap.auto(24).toTypedArray()

    private val variants: Map<String, () -> ResolutionLadder?> = linkedMapOf(
        "без лестницы" to { null },
        "лестница" to { resolutionLadder(fps = 24) },
        "рывок без очереди" to ladder(*auto, timing = LadderTiming(rushQueueMs = 0)),
        "без рывка у дна" to ladder(*auto.map { it.copy(rushAtOrBelowKbps = 0) }.toTypedArray()),
        "подъём и на сбросе" to ladder(*auto, timing = LadderTiming(upCalmNeedsSteadyTarget = false)),
        "без быстрого подъёма" to ladder(*auto, timing = LadderTiming(upQuickShare = 1_000.0)),
        "только 1080↔720" to ladder(auto[0]),
        "сразу 1080↔540" to ladder(LadderGap(1_080, 540, 300, 400, 200)),
        "старые 1100/2000" to ladder(LadderGap(1_080, 720, 1_100, 2_000), auto[1]),
    )

    /**
     * Все прогулки со всеми вариантами — для решения, рядом с прежним. Было 21.12.2026 (итог, звук, битых, смен 1080↔720):
     * слабая — без лестницы 51,6 / 85,6 % / 90 с, с лестницей 50,2 / 88,4 % / 72 с / 16,5; с пилой — 61,0 / 89,3 % / 60 с и
     * 62,7 / 95,5 % / 26 с / 11,3; застрявшая — 77,0 и 76,4 / 3,5 смены; камера — 75,6 и 73,0; быстрая — без смен.
     *
     * Подъём только при ровной цели (сброс автобитрейта начинает отсчёт заново) и быстрый — строго выше 2× порога, 21.12.2026:
     * слабая 49,5 / 88,3 % / 72 с / 13,3 смены 1080↔720 (было 16,5); с пилой 62,1 / 96,4 % / 22 с / 6,3 (было 11,3). Итог ниже на
     * 0,5–0,7, зато переключений OBS на треть-половину меньше, а звука и целых секунд больше.
     */
    @Test
    fun `лестница на прогулках`() {
        val table = walks.associateWith { walk -> variants.mapValues { (name, make) -> runs(walk, name, make) } }
        for ((walk, byVariant) in table) {
            val was = byVariant.getValue("без лестницы")
            val now = byVariant.getValue("лестница")
            val minutes = walk.trace.size / 60.0
            // зритель в целом не теряет: меньше бит, но они доходят
            assertTrue(now.score >= was.score - 3.5, "${walk.name}: $now\n$was")
            // звук и целость картинки не хуже: на 720 кодер сжимает и то, что 1080 не мог
            assertTrue(now.audio >= was.audio - 0.5 && now.broken <= was.broken + 1, "${walk.name}: $now\n$was")
            // переход 1080↔720 стоит тишины в OBS — не чаще двух раз в минуту
            assertTrue(now.fullSwitches <= max(5.0, minutes * 2), "${walk.name}: $now")
        }
        for (bad in listOf(walks[0], walks[4])) {
            val was = table.getValue(bad).getValue("без лестницы")
            val now = table.getValue(bad).getValue("лестница")
            assertTrue(now.audio >= was.audio + 2 && now.broken <= was.broken - 15, "${bad.name}: $now\n$was")
        }
        // сброс автобитрейта — не время идти наверх: на пиле OBS переключается реже
        val saw = table.getValue(walks[4])
        assertTrue(saw.getValue("лестница").fullSwitches < saw.getValue("подъём и на сбросе").fullSwitches, "${saw.values}")
        // на хорошей сети кадр не трогаем
        assertEquals(0.0, table.getValue(walks[1]).getValue("лестница").switches)
    }

    private companion object {
        const val FULL = 1_080
        const val SEEDS = 8
        const val SAMPLE_SEC = 0.2
    }
}
