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
    private fun sum(net: String, maxKbps: Int): Sum {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (1..SEEDS).map { seed ->
                pool.submit(Callable { CeilingStudy.run(CeilingStudy.nets.getValue(net), CeilingStudy.encoders.getValue("сложная"), maxKbps, null, seed) })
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

    private companion object {
        const val SEEDS = 8
    }
}
