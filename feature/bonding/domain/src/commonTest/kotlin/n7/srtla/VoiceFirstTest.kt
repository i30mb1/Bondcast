package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrDecision
import n7.srtla.abr.AbrSample
import n7.srtla.abr.Sparing
import n7.srtla.abr.abrController
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Когда автобитрейт просит замереть и сжать звук, а когда возвращает всё обратно. */
class VoiceFirstTest {

    private val config = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000, floorKbps = 150, extraKbps = 200, thinExtraKbps = 80)

    /** Одна сеть с очередью. Кодер слушается, если [obeys]: иначе звук остаётся полным, что ни проси. */
    private inner class Air(voiceFirst: Boolean = true, private val obeys: Boolean = true) {
        private val abr = abrController(config, voiceFirst).also { it.reset(config.startKbps) }
        var capacityKbps = 10_000
        private var target = config.startKbps
        private var sparing = Sparing.None
        private var queueKbit = 0.0
        private var now = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        val log = ArrayList<AbrDecision>()

        /** Телефон заснул или завис: замеров не было. */
        fun pause(seconds: Int) {
            now += seconds * 1_000_000_000L
        }

        fun run(seconds: Int): List<AbrDecision> {
            val from = log.size
            repeat(seconds * 5) {
                val thin = sparing.thinAudio && obeys
                val wire = (if (sparing.stillPicture) 20 else target) + (if (thin) 80 else 200)
                queueKbit += wire * 0.2
                val sent = min(queueKbit, capacityKbps * 0.2)
                queueKbit = min(queueKbit - sent, capacityKbps * 1.5)
                delivered += sent * 125
                now += 200_000_000L
                val rtt = 60 + (queueKbit * 1_000 / capacityKbps).toInt()
                val decision = abr.onSample(AbrSample(now, rtt, max(rtt, 1), delivered.toLong(), 0, 0, thinAudio = thin))
                target = decision.targetKbps
                sparing = decision.sparing
                log.add(decision)
            }
            return log.subList(from, log.size)
        }
    }

    @Test
    fun `на хорошей сети битрейт тот же что без правила`() {
        val plain = Air(voiceFirst = false)
        val guarded = Air()
        for (kbps in listOf(10_000, 3_000, 6_000, 2_000, 10_000)) {
            plain.capacityKbps = kbps
            guarded.capacityKbps = kbps
            plain.run(20)
            guarded.run(20)
        }
        assertEquals(plain.log, guarded.log)
        assertTrue(guarded.log.all { it.sparing == Sparing.None })
    }

    @Test
    fun `сеть кончилась — картинка замирает и звук тоньше`() {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        val decisions = air.run(10)
        assertTrue(decisions.take(25).any { it.sparing.stillPicture }, "за 5 с картинка не замерла")
        assertTrue(decisions.last().sparing.thinAudio)
    }

    @Test
    fun `сеть вернулась — картинка сразу а звук когда сеть показала себя`() {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        air.capacityKbps = 10_000
        val back = air.run(60)
        assertFalse(back.drop(15).any { it.sparing.stillPicture }, "картинка стоит и после 3 с хорошей сети")
        assertTrue(back.take(15 * 5).all { it.sparing.thinAudio }, "звук вернулся раньше срока")
        assertEquals(Sparing.None, back.last().sparing)
        assertEquals(config.maxKbps, back.last().targetKbps)
    }

    @Test
    fun `звук не прыгает туда и сюда на границе`() {
        val air = Air()
        air.run(10)
        repeat(10) {
            air.capacityKbps = 250
            air.run(6)
            air.capacityKbps = 900
            air.run(6)
        }
        val flips = air.log.zipWithNext().count { (a, b) -> a.sparing.thinAudio != b.sparing.thinAudio }
        assertTrue(flips <= 1, "звук менялся $flips раз за две минуты")
    }

    /** Прогулка 20.12.2026: раз в несколько секунд битрейт на мгновение проваливался, и отсчёт двадцати хороших секунд шёл заново. */
    @Test
    fun `короткие провалы не мешают вернуть полный звук`() {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        repeat(10) {
            air.capacityKbps = 3_000
            air.run(7)
            air.capacityKbps = 500
            air.run(1)
        }
        val after = air.log.takeLast(80 * 5)
        val low = after.drop(15 * 5).map { it.targetKbps < 1_000 }
        assertTrue(low.zipWithNext().count { (a, b) -> !a && b } >= 5, "битрейт не проваливался, проверять нечего")
        assertFalse(after.last().sparing.thinAudio, "звук так и не вернулся")
    }

    /** Сжатый звук, а дальше по очереди: [good] секунд сеть хорошая, [bad] — нет. Битрейты и решения после первой минуты. */
    private fun swing(good: Int, bad: Int): List<AbrDecision> {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        val from = air.log.size
        repeat(240 / (good + bad)) {
            air.capacityKbps = 3_000
            air.run(good)
            air.capacityKbps = 500
            air.run(bad)
        }
        return air.log.drop(from)
    }

    @Test
    fun `сеть чаще плохая — звук остаётся сжатым`() {
        val all = swing(good = 4, bad = 6)
        assertTrue(all.any { it.targetKbps >= 1_000 }, "хороших мгновений не было, проверять нечего")
        assertTrue(all.all { it.sparing.thinAudio })
    }

    /** Вернуть полный звук тут можно только на несколько секунд, до следующего провала. */
    @Test
    fun `сеть хорошая лишь чуть чаще — звук остаётся сжатым`() {
        val all = swing(good = 9, bad = 4)
        val share = all.count { it.targetKbps >= 1_000 } * 100 / all.size
        assertTrue(share in 52..70, "хорошего времени $share %")
        assertTrue(all.all { it.sparing.thinAudio })
    }

    @Test
    fun `после долгой плохой полосы полный звук ждать дольше не надо`() {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        air.capacityKbps = 600
        air.run(180)
        assertTrue(air.log.last().sparing.thinAudio)
        air.capacityKbps = 10_000
        assertFalse(air.run(26).last().sparing.thinAudio)
    }

    @Test
    fun `перерыв в замерах хорошим временем не считается`() {
        val air = Air()
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        air.capacityKbps = 10_000
        assertTrue(air.run(8).last().targetKbps >= 1_000)
        air.pause(60)
        assertTrue(air.run(1).last().sparing.thinAudio)
    }

    @Test
    fun `понадобился снова — полного звука ждём вдвое дольше`() {
        val air = Air()
        fun back(): Int {
            air.capacityKbps = 150
            air.run(20)
            assertTrue(air.log.last().sparing.thinAudio)
            air.capacityKbps = 10_000
            return air.run(80).indexOfFirst { !it.sparing.thinAudio }.also { assertTrue(it > 0, "звук так и не вернулся") } / 5
        }
        air.run(10)
        air.capacityKbps = 150
        air.run(20)
        air.capacityKbps = 10_000
        while (air.run(1).last().sparing.thinAudio) Unit
        val second = back()
        assertTrue(second in 39..50, "вернулся через $second с")
    }

    @Test
    fun `новое соединение начинается с полного звука`() {
        val abr = abrController(config, voiceFirst = true)
        abr.reset(config.startKbps)
        var now = 1_000_000_000L
        fun sample(rtt: Int): AbrDecision {
            now += 200_000_000L
            return abr.onSample(AbrSample(now, rtt, rtt, 1_000, 0, 0))
        }
        repeat(5) { sample(60) }
        repeat(50) { sample(60 + it * 100) }
        assertEquals(Sparing(thinAudio = true, stillPicture = true), sample(5_000).sparing)
        abr.reset(config.startKbps)
        assertEquals(Sparing.None, sample(60).sparing)
    }

    @Test
    fun `линк пропал а очереди нет — звук остаётся обычным`() {
        val abr = abrController(config, voiceFirst = true)
        abr.reset(config.startKbps)
        var now = 1_000_000_000L
        var bytes = 1_000_000L
        val decisions = List(200) {
            now += 200_000_000L
            bytes += 125_000
            abr.onSample(AbrSample(now, 60, 60, bytes, 0, 0, lostShare = if (it == 100) 1.0 else 0.0))
        }
        assertTrue(decisions.all { it.sparing == Sparing.None })
    }

    @Test
    fun `кодер не сжал звук — битрейт не завышаем`() {
        fun settled(obeys: Boolean): Double {
            val air = Air(obeys = obeys)
            air.run(10)
            air.capacityKbps = 700
            return air.run(60).drop(150).map { it.targetKbps }.average()
        }
        val full = settled(obeys = false)
        assertTrue(full <= 560, "видео $full и звук 200 не влезают в 700")
    }
}
