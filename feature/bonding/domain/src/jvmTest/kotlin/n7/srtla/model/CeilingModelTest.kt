package n7.srtla.model

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/** Прежний потолок 4500 против нынешнего 8000 на одних и тех же сетях. Полный набор — [CeilingStudy]. */
class CeilingModelTest {
    private class Sum(runs: List<VoiceResult>) {
        val video = runs.map { it.videoPercent }.average()
        val audio = runs.map { it.audio }.average()
        val kbps = runs.map { it.video }.average()
        val frozen = runs.map { it.frozen }.average()
        val thin = runs.map { it.thin }.average()
        override fun toString() = "видео %.1f%%, звук %.1f%%, %.0f кбит/с, стоит %.2f%%, тонкий %.1f%%".format(video, audio, kbps, frozen, thin)
    }

    /** В четыре потока: больше прогонов разом не помещается в память тестов. */
    private fun sum(net: String, maxKbps: Int, kind: String = "сложная"): Sum {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (1..SEEDS).map { seed ->
                pool.submit(Callable { CeilingStudy.run(CeilingStudy.nets.getValue(net), CeilingStudy.encoders.getValue(kind), maxKbps, null, seed, CeilingStudy.rigOf(kind)) })
            }
            return Sum(runs.map { it.get() })
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `на слабой сети новый потолок ничего не портит`() {
        for (net in listOf("прогулка слабая", "сотовая 1500", "сотовая 3000", "улица 3000", "сотовая с заминками", "старт 1000")) {
            val old = sum(net, 4_500)
            val new = sum(net, 8_000)
            assertTrue(new.video > old.video - 0.3 && new.audio > old.audio - 0.3 && new.frozen < old.frozen + 0.5, "$net: $old → $new")
        }
    }

    @Test
    fun `на хорошей сети битрейт выше и картинка не замирает`() {
        for (net in listOf("сотовая 10000", "WiFi дома 50000")) {
            val old = sum(net, 4_500)
            val new = sum(net, 8_000)
            assertTrue(new.kbps > old.kbps * 1.2 && new.video > 99.9 && new.audio > 99.9 && new.frozen < 0.1 && new.thin < 0.1, "$net: $old → $new")
        }
    }

    @Test
    fun `WiFi пропал на полном битрейте и сотовая подхватила`() {
        val new = sum("WiFi умер, 3000", 8_000)
        assertTrue(new.audio > 99.5 && new.frozen * 120 / 100 < 2, "$new")
    }

    /** Цена высокого битрейта: пока пропажу замечаем, уходит вдвое больше. Здесь — чтобы она не выросла незаметно. */
    @Test
    fun `WiFi пропал на полном битрейте а сотовая слабая`() {
        for ((net, audio, frozenSec) in listOf(Triple("WiFi умер, 600", 93.0, 18.0), Triple("WiFi умер, 1000", 95.0, 9.0), Triple("провал 1500", 97.0, 7.0))) {
            val new = sum(net, 8_000)
            assertTrue(new.audio > audio && new.frozen * 120 / 100 < frozenSec, "$net: $new")
        }
    }

    @Test
    fun `простая сцена скрыла просевшую сеть и сложная её не забивает`() {
        for (net in listOf("сцена 2500", "сцена 3000")) {
            val new = sum(net, 8_000, "простая середина")
            assertTrue(new.audio > 99.8 && new.frozen * 120 / 100 < 0.5, "$net: $new")
        }
    }

    @Test
    fun `на iPhone потолок 6000 держит провал сотовой`() {
        val new = sum("провал 3000", 6_000, "iPhone")
        assertTrue(new.audio > 99.5 && new.frozen * 120 / 100 < 1.5, "$new")
    }

    private companion object {
        const val SEEDS = 8
    }
}
