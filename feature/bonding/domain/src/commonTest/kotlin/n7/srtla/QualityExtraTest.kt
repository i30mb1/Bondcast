package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrDecision
import n7.srtla.abr.AbrSample
import n7.srtla.abr.QUALITY_EXTRA_MAX
import n7.srtla.abr.abrController
import n7.srtla.abr.encoderAskKbps
import n7.srtla.abr.raiseCare
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Надбавка у кодера сверх битрейта и шаг подъёма: и то и другое — по запасу сети. */
class QualityExtraTest {
    private val auto = AbrConfig(minKbps = 800, maxKbps = 8_000, latencyMs = 1_000, floorKbps = 150, extraKbps = 200)

    /** Канал с очередью без дна; кодер даёт ровно прошенное. */
    private inner class Net(var capacityKbps: Double) {
        val abr = abrController(auto).also { it.reset(auto.startKbps) }
        private var last = AbrDecision(auto.startKbps, changed = false, reason = "start")
        private var queueKbit = 0.0
        private var nanos = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        private var lost = 0

        fun run(seconds: Int, lossShare: Double = 0.0): List<AbrDecision> = List(seconds * 5) {
            queueKbit += (encoderAskKbps(last.targetKbps, last.qualityExtra) + 200) * 0.2
            val sent = min(queueKbit, capacityKbps * 0.2)
            queueKbit -= sent
            delivered += sent * 125
            lost += (sent * 125 / 1_360 * lossShare).toInt()
            nanos += 200_000_000L
            val rtt = 60 + min(queueKbit * 1_000 / capacityKbps, 5_000.0).toInt()
            last = abr.onSample(AbrSample(nanos, rtt, rtt, delivered.toLong(), lost, 0))
            last
        }
    }

    /** На прогулке 20.12.2026 при заданных 2285 уходило 3373: просьба росла уже с 1500. */
    @Test
    fun `сеть меньше обычного битрейта надбавки не получает`() {
        for (kbps in listOf(1_000.0, 2_000.0, 3_000.0, 4_000.0)) {
            assertTrue(Net(kbps).run(120).all { it.qualityExtra == 0.0 }, "$kbps")
        }
    }

    @Test
    fun `на свободной сети надбавка полная через несколько секунд и растёт частями`() {
        val all = Net(50_000.0).run(12)
        assertTrue(all.zipWithNext().all { (a, b) -> b.qualityExtra - a.qualityExtra < 0.11 })
        assertTrue(all.filter { it.qualityExtra > 0 }.all { it.targetKbps >= 4_500 })
        assertEquals(QUALITY_EXTRA_MAX, all.last().qualityExtra)
    }

    /** Отняли бы её на ровном месте — поток прыгнул бы на четверть ни с того ни с сего. */
    @Test
    fun `надбавку отнимаем только вместе со снижением битрейта`() {
        val net = Net(50_000.0)
        val full = net.run(30)
        net.capacityKbps = 2_000.0
        val all = full + net.run(60)
        val taken = all.zipWithNext().filter { (a, b) -> b.qualityExtra < a.qualityExtra }
        assertEquals(1, taken.size)
        assertTrue(taken.single().second.reason.startsWith("down"), taken.single().second.reason)
        assertEquals(0.0, all.last().qualityExtra)
    }

    /** Сети 5000 хватает на битрейт и часть надбавки: раньше туда слали 5850 и она захлёбывалась раз в четыре секунды. */
    @Test
    fun `сеть чуть шире обычного битрейта не забиваем надбавкой снова и снова`() {
        val all = Net(5_000.0).run(300).drop(100)
        val cuts = all.count { it.changed && it.reason.startsWith("down") }
        assertTrue(cuts < 20, "снижений $cuts за пять минут")
        assertTrue(all.map { it.targetKbps }.average() > 4_300)
    }

    /** Очереди нет, битрейт роняют сами потери. Без надбавки на такой сети качество было бы на треть ниже. */
    @Test
    fun `потери без очереди надбавке не мешают`() {
        val net = Net(50_000.0)
        net.run(15)
        val all = net.run(60, lossShare = 0.12)
        assertTrue(all.any { it.reason.startsWith("down:loss") }, "снижений из-за потерь не было")
        assertTrue(all.filter { it.targetKbps in 2_500..4_400 }.all { it.qualityExtra > 0.25 })
    }

    @Test
    fun `новое соединение начинается без надбавки`() {
        val net = Net(50_000.0)
        net.run(30)
        net.abr.reset(auto.startKbps)
        assertEquals(0.0, net.run(1).first().qualityExtra)
    }

    @Test
    fun `чем длиннее очередь тем мельче шаг подъёма`() {
        val steps = listOf(0.0, 10.0, 20.0, 30.0).map { raiseCare(excessMs = it, highMs = 80.0) }
        assertEquals(steps.sortedDescending(), steps)
        assertTrue(steps.first() > 1 && steps.last() < 0.2, "$steps")
        // порог вдвое выше — сеть дрожит, и те же миллисекунды значат меньше
        assertTrue(raiseCare(20.0, 160.0) > raiseCare(20.0, 80.0))
        assertEquals(steps.first(), raiseCare(-5.0, 80.0))
    }
}
