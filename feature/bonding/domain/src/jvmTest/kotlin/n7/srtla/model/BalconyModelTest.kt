package n7.srtla.model

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/** Эфир 22.12.2026 с балкона и две его беды порознь, см. [BalconyNet]. Рядом с порогами — что выходило до правок. */
class BalconyModelTest {
    private class Sum(val name: String, seconds: Int, runs: List<VoiceResult>) {
        val audio = runs.map { it.audio }.average()
        val kbps = runs.map { it.video }.average()
        val frozenSec = runs.map { it.frozen }.average() * seconds / 100
        val queueMs = runs.map { it.queueMs }.average()
        val cuts = runs.map { it.cuts }.average()
        override fun toString() =
            "%s: звук %.2f%%, %.0f кбит/с, стоит %.1f с, очередь %.0f мс, снижений %.1f в минуту".format(name, audio, kbps, frozenSec, queueMs, cuts)
    }

    private fun sum(name: String, kind: String = "послушный"): Sum {
        val net = CeilingStudy.nets.getValue(name)
        val encoder = CeilingStudy.encoders.getValue(kind)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (1..SEEDS).map { seed -> pool.submit(Callable { CeilingStudy.run(net, encoder, 8_000, null, seed, CeilingStudy.rigOf(kind)) }) }
            return Sum(name, net.seconds, runs.map { it.get() }).also(::println)
        } finally {
            pool.shutdown()
        }
    }

    /** Было: звук 94,1 %, 3821 кбит/с, очередь 330 мс. */
    @Test
    fun `на балконе сотовая не завалена и звука больше`() {
        val now = sum("балкон")
        assertTrue(now.audio > 94.8 && now.kbps > 3_900 && now.queueMs < 200, "$now")
    }

    @Test
    fun `слабая сотовая не тянет вниз эфир после заминки Wi-Fi`() {
        val runs = listOf("замер 1.0 сот 170", "пропал 1.0 сот 170", "замер 2.0 сот 170", "пропал 2.0 сот 170").map(::sum)
        val one = runs.take(2)
        val two = runs.drop(2)
        assertTrue(one.all { it.kbps > 6_000 && it.audio > 99.7 }, "$one")
        assertTrue(two.all { it.kbps > 5_400 && it.audio > 98.8 }, "$two")
    }

    /** Разгон не должен стоить ничего там, где сотовая и правда быстрая. */
    @Test
    fun `здоровая сотовая подхватывает эфир так же скоро`() {
        for (name in listOf("ожила 10000 замер 4.0", "ожила 10000 пропал 4.0", "ожила 10000 пропал 20.0")) {
            val now = sum(name)
            assertTrue(now.audio > 99.9 && now.frozenSec < 0.4, "$now")
        }
        for (name in listOf("ожила 3000 замер 1.0", "ожила 3000 пропал 1.0")) {
            val now = sum(name)
            assertTrue(now.audio > 99.9 && now.frozenSec < 1.2, "$now")
        }
    }

    /** Долгий ответ — ещё не очередь. С пределом 100 мс картинка стояла 3,7 и 9,3 с вместо 1,9 и 5,2. */
    @Test
    fun `далёкая быстрая сотовая подхватывает эфир без разгона с нуля`() {
        val kind = "iPhone, замеры раз в секунду"
        val short = sum("далёкая 300 пропал 4", kind)
        assertTrue(short.audio > 99.9 && short.frozenSec < 2.6, "$short")
        val long = sum("далёкая 300 пропал 20", kind)
        assertTrue(long.audio > 99.9 && long.frozenSec < 6.5, "$long")
    }

    /**
     * С частыми замерами до пропажи Wi-Fi везём на треть больше, 3036 кбит/с вместо 2291, и терять есть что: картинка стоит 3,4 с
     * вместо 1,9. У Android в той же сети 4,8 с.
     */
    @Test
    fun `на iPhone частые замеры на далёкой сотовой качества не отнимают`() {
        val short = sum("далёкая 300 пропал 4", "iPhone")
        assertTrue(short.audio > 99.9 && short.kbps > 2_850 && short.frozenSec < 3.9, "$short")
        val long = sum("далёкая 300 пропал 20", "iPhone")
        assertTrue(long.audio > 99.9 && long.kbps > 3_250 && long.frozenSec < 8, "$long")
    }

    private companion object {
        const val SEEDS = 24
    }
}
