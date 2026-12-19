package n7.srtla.model

import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Запас против прежнего поведения в одних и тех же сетях. Числа каждого прогона — в отчёте теста;
 * на трёх seed «до» и «после» расходятся и случайно, поэтому их десять, а подбирать пороги — на двадцати.
 */
class SpareLinkModelTest {

    @Test
    fun `медленная сотовая не портит хороший Wi-Fi`() {
        for (kbps in listOf(50.0, 100.0, 300.0)) {
            val pair = compare("сотовая ${kbps.toInt()}") { listOf(wifi(), cell { kbps }) }
            pair.check()
            for (run in pair.after) {
                assertTrue(run.watchedKbps > 4_300, "$run")
                assertTrue(run.missed == 0 && run.cuts == 0 && run.sparePercent[1] > 90, "$run")
            }
        }
    }

    @Test
    fun `сотовая то быстрая то стоячая`() {
        for ((name, slow) in listOf("скачет 1000 и 60" to 60.0, "скачет 1000 и 3" to 3.0)) {
            val pair = compare(name) { listOf(wifi(), cell { if (it % 20 < 10) 1_000.0 else slow }) }
            pair.check(watched = 1.0)
            assertTrue(pair.after.all { it.watchedKbps > 4_200 })
        }
    }

    @Test
    fun `заминки Wi-Fi по 100 мс не отдают поток сотовой на 50 кбит-с`() {
        val pair = compare("Wi-Fi вздрагивает") { listOf(wifi({ if (it % 1.7 < 0.1) 0.0 else 20_000.0 }, jitterMs = 30), cell { 50.0 }) }
        pair.check()
        // среднее ловит ухудшение, нижняя граница — провал; требовать 4100 с каждого прогона значит ловить случайность
        assertTrue(pair.mean { it.watchedKbps }.second > 4_100, "${pair.after}")
        assertTrue(pair.after.all { it.watchedKbps > 3_800 }, "${pair.after}")
    }

    @Test
    fun `нужны обе сети — обе и работают`() {
        for ((first, second) in listOf(2_000.0 to 2_000.0, 3_000.0 to 1_000.0, 4_000.0 to 500.0)) {
            val pair = compare("обе $first и $second") { listOf(wifi({ first }), cell { second }) }
            pair.check(watched = 0.97)
            assertTrue(pair.mean { it.linkKbps[1] }.second > second * 0.8, "$second: ${pair.after}")
            assertTrue(pair.after.all { it.linkKbps[1] > second * 0.7 }, "$second: ${pair.after}")
        }
    }

    @Test
    fun `Wi-Fi умер на сороковой секунде и вернулся`() {
        for (kbps in listOf(2_000.0, 300.0)) {
            compare("Wi-Fi умер сотовая ${kbps.toInt()}") { listOf(wifi(dead = { it in 40.0..65.0 }), cell { kbps }) }.check()
        }
    }

    @Test
    fun `сотовая была в запасе и ожила к смерти Wi-Fi`() {
        val pair = compare("запас спасает") { listOf(wifi(dead = { it in 40.0..65.0 }), cell { if (it < 35) 60.0 else 3_000.0 }) }
        pair.check()
        assertTrue(pair.after.all { it.missed <= 5 }, "${pair.after}")
    }

    @Test
    fun `Wi-Fi сузился а сотовая сильная`() {
        compare("Wi-Fi сузился") { listOf(wifi({ if (it in 40.0..65.0) 300.0 else 20_000.0 }), cell { 3_000.0 }) }.check(watched = 0.93)
    }

    @Test
    fun `Wi-Fi часто замирает`() {
        for (kbps in listOf(2_000.0, 400.0, 50.0)) {
            compare("Wi-Fi замирает сотовая ${kbps.toInt()}") { seed -> listOf(wifi(freezes(seed)), cell { kbps }) }.check(missed = 1.25)
        }
    }

    @Test
    fun `три сети`() {
        compare("три одна стоит") { listOf(wifi(), cell { 2_000.0 }, cell(60) { 50.0 }) }.check()
        compare("три средние и стоячая") { listOf(wifi({ 2_000.0 }), cell { 1_500.0 }, cell(60) { 100.0 }) }.check()
        compare("три Wi-Fi умер") { listOf(wifi(dead = { it in 40.0..65.0 }), cell { 1_500.0 }, cell(60) { 1_500.0 }) }.check()
    }

    @Test
    fun `обе сети плохие`() {
        compare("обе 900 и 500") { listOf(wifi({ 900.0 }), cell { 500.0 }) }.check()
        compare("обе 700 и 450") { listOf(wifi({ 700.0 }), cell { 450.0 }) }.check()
        compare("две сотовые 1500 и 60") { listOf(cell(80) { 1_500.0 }, cell(120) { 60.0 }) }.check()
        compare("обе гуляют") { listOf(wifi({ 1_500 + 1_200 * sin(it / 3) }), cell { 1_200 + 1_000 * sin(it / 4 + 1) }) }.check(missed = 1.5)
    }

    /** Замирает в среднем раз в 7 с на 0,5–2 с. */
    private fun freezes(seed: Int): (Double) -> Double {
        val random = Random(seed * 31)
        val spans = ArrayList<ClosedFloatingPointRange<Double>>()
        var at = 8.0
        while (at < 90) {
            val length = 0.5 + random.nextDouble() * 1.5
            spans.add(at..at + length)
            at += length + 2 + random.nextDouble() * 8
        }
        return { t -> if (spans.any { t in it }) 0.0 else 20_000.0 }
    }
}
