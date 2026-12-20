package n7.srtla.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Слышно ли стримера, когда сеть почти ничего не несёт, и не мешает ли правило, когда с ней всё в порядке. */
class VoiceModelTest {

    private fun run(net: String, voiceFirst: Boolean = true): List<VoiceResult> =
        (1..SEEDS).toList().parallelStream().map { VoiceStudy.run(VoiceStudy.nets.getValue(net), VoiceStudy.Variant(voiceFirst), it) }.toList()

    private fun heard(net: String, before: ClosedFloatingPointRange<Double>, after: Double) {
        val old = run(net, voiceFirst = false).map { it.audio }.average()
        val new = run(net).map { it.audio }.average()
        println("%s: звука вовремя %.0f → %.0f %%".format(net, old, new))
        // без правила тут и правда плохо: иначе проверять нечего
        assertTrue(old in before && new >= after, "$net: $old → $new")
    }

    @Test
    fun `ровные 300 кбит в секунду`() = heard("ровная 300", 0.0..20.0, 80.0)

    @Test
    fun `ровные 400 кбит в секунду`() = heard("ровная 400", 0.0..20.0, 85.0)

    @Test
    fun `сеть как у окна`() = heard("скачет 120-480", 0.0..20.0, 75.0)

    @Test
    fun `домашний WiFi пропал и осталась слабая сотовая`() = heard("окно WiFi умер", 0.0..60.0, 75.0)

    @Test
    fun `на хорошей сети правило ничего не трогает`() {
        for (net in listOf("WiFi хороший", "сотовая с заминками", "потери 10%", "темнота", "WiFi умер, 8000")) {
            val plain = run(net, voiceFirst = false)
            val guarded = run(net)
            assertEquals(0.0, guarded.sumOf { it.switches + it.thin }, net)
            assertEquals(plain.map { it.audio to it.video }, guarded.map { it.audio to it.video }, net)
        }
    }

    @Test
    fun `в темноте на хорошей сети заминки не сжимают звук`() = assertEquals(0.0, run("темнота с заминками").sumOf { it.thin })

    private companion object {
        const val SEEDS = 8
    }
}
