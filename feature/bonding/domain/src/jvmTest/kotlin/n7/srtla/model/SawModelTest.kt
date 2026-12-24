package n7.srtla.model

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Прогулка 20.12.2026 (вечер): битрейт ходил пилой, 26 снижений в минуту, и сжатый звук не вернулся за восемь минут. Прежний код в
 * этой модели повторял прогулку: 27 снижений в минуту против 26, сжатый звук 392 с против 414, средний битрейт 1037 против 1076.
 */
class SawModelTest {
    private class Sum(val name: String, seconds: Int, runs: List<VoiceResult>) {
        val audio = runs.map { it.audio }.average()
        val kbps = runs.map { it.video }.average()
        val frozenSec = runs.map { it.frozen }.average() * seconds / 100
        val thinSec = runs.map { it.thin }.average() * seconds / 100
        val cuts = runs.map { it.cuts }.average()
        val queueMs = runs.map { it.queueMs }.average()
        val switches = runs.map { it.switches }.average()
        val shortSound = runs.map { it.shortSound }.average()
        override fun toString() = "%s: звук %.1f%%, %.0f кбит/с, стоит %.1f с, тонкий %.0f с, снижений %.1f в минуту, очередь %.0f мс, переходов звука %.1f, коротких кусков %.1f"
            .format(name, audio, kbps, frozenSec, thinSec, cuts, queueMs, switches, shortSound)
    }

    private fun sum(name: String, encoder: String = "послушный", maxKbps: Int = 8_000): Sum {
        val net = CeilingStudy.nets.getValue(name)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (1..SEEDS).map { seed -> pool.submit(Callable { CeilingStudy.run(net, CeilingStudy.encoders.getValue(encoder), maxKbps, null, seed, CeilingStudy.rigOf(encoder)) }) }
            return Sum(name, net.seconds, runs.map { it.get() }).also(::println)
        } finally {
            pool.shutdown()
        }
    }

    /** Было: сжатый 392 с из 478, 26,6 снижений в минуту, очередь 209 мс, 1143 кбит/с при звуке, сжатом почти всё время. */
    @Test
    fun `на прогулке полный звук возвращается и пила реже`() {
        val now = sum("прогулка с пилой")
        assertTrue(now.thinSec < 320 && now.cuts < 24 && now.queueMs < 200, "$now")
        assertTrue(now.audio > 96.5 && now.kbps > 1_060 && now.frozenSec < 44, "$now")
        assertTrue(now.switches < 5.5 && now.shortSound < 0.3, "$now")
    }

    /**
     * Прогулка 23.12.2026. На телефоне: картинка стояла 123 с, звук сжат всё время, цель в среднем 364 кбит/с, очередь 580 мс. Здесь:
     * 127 с, 286 с, 331 кбит/с и 468 мс.
     */
    @Test
    fun `на 3G доходит голос`() {
        val now = sum("прогулка 3G")
        assertTrue(now.audio > 85.5 && now.kbps > 295 && now.frozenSec < 135 && now.queueMs < 520, "$now")
    }

    /**
     * Прогулка 24.12.2026. На телефоне до 18:29:13: цель в среднем 1228 кбит/с, 21,6 снижений в минуту, сжатый звук 333 с из 600.
     * Прежний код здесь: 1232 кбит/с видео, 22,9 снижений, сжатый 310 с, очередь 201 мс.
     */
    @Test
    fun `вечером сжатый звук уходит раньше и пила реже`() {
        val now = sum("прогулка вечером")
        assertTrue(now.thinSec < 285 && now.cuts < 22.6 && now.queueMs < 195, "$now")
        assertTrue(now.audio > 96.3 && now.kbps > 1_150 && now.frozenSec < 63, "$now")
        assertTrue(now.switches < 4.5 && now.shortSound < 0.3, "$now")
    }

    /** Провал на 10 с каждые 45: полный звук возвращался и тут же уходил, 7 переходов за пять с половиной минут. */
    @Test
    fun `звук не прыгает туда и сюда из-за редких провалов`() {
        val now = sum("2500 и 200")
        assertTrue(now.switches < 6, "$now")
    }

    /** Было: 5650 кбит/с, а пока каждую заминку ставили в вину надбавке — 4480. */
    @Test
    fun `широкая сеть с заминками качества не теряет`() {
        val now = sum("замирает раз в 12 с")
        assertTrue(now.kbps > 5_150 && now.frozenSec < 0.5, "$now")
    }

    /** Замеры раз в секунду показывают очередь поздно, и смелый шаг подъёма забивал сеть: звук 69,7 % вместо 72,4. */
    @Test
    fun `при редких замерах шаг подъёма прежний`() {
        val now = sum("600 и 4000", encoder = "iPhone, замеры раз в секунду", maxKbps = 6_000)
        assertTrue(now.audio > 71 && now.frozenSec < 131, "$now")
    }

    /** Было с замерами раз в секунду: звук 95,4 %, 975 кбит/с, стоит 52,9 с, а на быстрой прогулке 2933 кбит/с и 2,1 с. */
    @Test
    fun `на iPhone частые замеры не дают картинке встать`() {
        val saw = sum("прогулка с пилой", encoder = "iPhone", maxKbps = 6_000)
        assertTrue(saw.audio > 96.5 && saw.kbps > 1_050 && saw.frozenSec < 44, "$saw")
        val fast = sum("прогулка быстрая", encoder = "iPhone", maxKbps = 6_000)
        assertTrue(fast.kbps > 3_100 && fast.frozenSec < 0.5, "$fast")
    }

    /** Было: 29, 33 и 25 снижений в минуту при 2488, 4416 и 2016 кбит/с. */
    @Test
    fun `ровную сеть сами не забиваем`() {
        for ((net, kbps) in listOf("сотовая 3000" to 2_450, "сотовая 5000" to 4_250, "сотовая 2500" to 2_000)) {
            val now = sum(net)
            assertTrue(now.cuts < 18 && now.kbps > kbps && now.frozenSec < 0.1, "$now")
        }
    }

    /** Сеть, которой полный звук не по силам, его так и не получает. */
    @Test
    fun `на слабой сети звук остаётся сжатым`() {
        for ((net, audio) in listOf("сотовая 300" to 87.0, "сотовая 400" to 91.0, "скачет 120-480" to 79.0)) {
            val now = sum(net)
            assertTrue(now.thinSec > CeilingStudy.nets.getValue(net).seconds * 0.95 && now.audio > audio, "$now")
        }
    }

    /** Было: 4622 кбит/с. Очереди там нет, и надбавка качества остаётся. */
    @Test
    fun `потери без очереди не роняют битрейт`() {
        val now = sum("потери 7%")
        assertTrue(now.kbps > 4_300 && now.audio > 99.9, "$now")
    }

    private companion object {
        const val SEEDS = 8
    }
}
