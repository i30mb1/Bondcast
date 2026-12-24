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
    private inner class Net(var capacityKbps: Double, config: AbrConfig = auto) {
        val abr = abrController(config).also { it.reset(auto.startKbps) }
        var last = AbrDecision(auto.startKbps, changed = false, reason = "start")
        var sample: AbrSample? = null

        /** Больше сцене не нужно: в темноте кодер отдаёт мало, сколько ни задай. */
        var sceneKbps = Int.MAX_VALUE
        private var queueKbit = 0.0
        private var queueMs = 0
        private var stoppedSteps = 0
        private var nanos = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        private var lost = 0

        fun run(seconds: Int, lossShare: Double = 0.0): List<AbrDecision> = List(seconds * 5) { step(lossShare) }

        fun step(lossShare: Double = 0.0, jitterMs: Int = 0): AbrDecision {
            queueKbit += (min(sceneKbps, encoderAskKbps(last.targetKbps, last.qualityExtra)) + 200) * 0.2
            val sent = min(queueKbit, capacityKbps * 0.2)
            queueKbit -= sent
            delivered += sent * 125
            lost += (sent * 125 / 1_360 * lossShare).toInt()
            nanos += 200_000_000L
            // сеть замерла — подтверждений нет, и рост задержки виден только через полсекунды
            stoppedSteps = if (capacityKbps > 0) 0 else stoppedSteps + 1
            if (capacityKbps > 0) queueMs = min(queueKbit * 1_000 / capacityKbps, 5_000.0).toInt() else if (stoppedSteps > 2) queueMs += 200
            val rtt = 60 + jitterMs + queueMs
            val sample = AbrSample(nanos, rtt, rtt, delivered.toLong(), lost, 0).also { this.sample = it }
            last = abr.onSample(sample)
            return last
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
        // секунда без очереди, потом ступени по 0,9 с
        val partial = all.count { it.targetKbps >= 4_500 && it.qualityExtra < QUALITY_EXTRA_MAX }
        assertTrue(partial in 12..17, "от 4500 до полной надбавки $partial замеров")
    }

    /** Тот же замер прочитали дважды: решать не по чему, и всё остаётся как было. */
    @Test
    fun `повторный замер надбавку не роняет`() {
        val net = Net(50_000.0)
        net.run(15)
        val again = net.abr.onSample(net.sample!!)
        assertEquals("skip", again.reason)
        assertEquals(QUALITY_EXTRA_MAX, again.qualityExtra)
    }

    /** Предел ниже обычного битрейта сдвинули посреди эфира: у предела сеть с запасом, и надбавка положена и там. */
    @Test
    fun `с новым пределом надбавку считаем от него`() {
        val net = Net(50_000.0)
        net.run(15)
        net.abr.updateConfig(auto.copy(maxKbps = 3_000))
        val all = net.run(10)
        assertEquals(3_000, all.last().targetKbps)
        assertEquals(QUALITY_EXTRA_MAX, all.last().qualityExtra)
    }

    /** Было: каждую заминку ставили в вину надбавке, и через пару минут её не было уже до конца эфира. */
    @Test
    fun `короткие заминки широкой сети надбавку не отнимают`() {
        val net = Net(20_000.0)
        net.run(15)
        val all = List(20) {
            net.capacityKbps = 0.0
            val stalled = List(4) { net.step() }
            net.capacityKbps = 20_000.0
            stalled + net.run(14)
        }
        assertTrue(all.all { round -> round.any { it.reason.startsWith("down") } }, "сеть не споткнулась, проверять нечего")
        assertTrue(all.all { it.last().qualityExtra == QUALITY_EXTRA_MAX }, all.map { it.last().qualityExtra }.toString())
    }

    /** Споткнулись на добавке выше обычного битрейта: надбавка ни при чём, и ждать с ней незачем. */
    @Test
    fun `срыв выше обычного битрейта надбавке в вину не ставим`() {
        val net = Net(50_000.0)
        assertTrue(net.run(60).last().targetKbps > 5_000)
        net.capacityKbps = 4_000.0
        while (!net.step().reason.startsWith("down")) Unit
        net.capacityKbps = 6_000.0
        val back = net.run(14)
        assertEquals(QUALITY_EXTRA_MAX, back.maxOf { it.qualityExtra })
    }

    @Test
    fun `после долгого спокойствия прежние срывы забыты`() {
        val net = Net(5_000.0, auto.copy(maxKbps = 4_500))
        net.run(120)
        net.capacityKbps = 50_000.0
        assertEquals(QUALITY_EXTRA_MAX, net.run(400).last().qualityExtra)
        net.capacityKbps = 3_000.0
        while (!net.step().reason.startsWith("down")) Unit
        // на битрейт и полную надбавку хватает впритык: прощать не за что
        net.capacityKbps = 6_100.0
        val back = net.run(60).indexOfFirst { it.qualityExtra == QUALITY_EXTRA_MAX } / 5
        assertTrue(back in 8..20, "надбавка вернулась через $back с")
    }

    /** Потери кончились, а битрейт мал уже из-за темноты. */
    @Test
    fun `без потерь надбавки ниже обычного битрейта нет`() {
        val net = Net(50_000.0)
        net.run(15)
        net.run(60, lossShare = 0.12)
        net.sceneKbps = 1_000
        val all = net.run(90).takeLast(100)
        assertTrue(all.all { it.targetKbps in 1_600..4_000 }, "${all.last()}")
        assertTrue(all.all { it.qualityExtra == 0.0 })
    }

    /** Потери на узкой сети — от её же очереди: запаса там нет. */
    @Test
    fun `сеть с очередью и потерями надбавки не получает`() {
        val net = Net(2_500.0)
        net.run(10)
        assertTrue(net.run(120, lossShare = 0.12).all { it.qualityExtra == 0.0 })
    }

    /** Задержка почти всегда на 30 мс выше наименьшей: это дрожит сеть, а не копится очередь. */
    @Test
    fun `на дрожащей сети растём так же быстро`() {
        fun seconds(jitterMs: Int): Double {
            // узкая сеть, чтобы разгон начала эфира кончился
            val net = Net(1_000.0)
            net.run(30)
            net.capacityKbps = 50_000.0
            var n = 0
            while (net.step(jitterMs = if (n % 35 == 0) 0 else jitterMs).targetKbps < 4_400 && n < 500) n++
            return n / 5.0
        }
        val calm = seconds(0)
        val shaky = seconds(30)
        assertTrue(shaky < calm * 1.5, "спокойная $calm с, дрожащая $shaky с")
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
        assertEquals(QUALITY_EXTRA_MAX, net.last.qualityExtra)
        // не с малого, а с обычного битрейта: с малого она обнулилась бы и сама
        net.abr.reset(4_500)
        val all = net.run(1)
        assertTrue(all.all { it.targetKbps >= 4_500 && it.qualityExtra == 0.0 }, "$all")
    }

    @Test
    fun `чем длиннее очередь тем мельче шаг подъёма`() {
        val steps = listOf(0.0, 10.0, 20.0, 30.0).map { raiseCare(excessMs = it, highMs = 80.0, targetKbps = 3_000) }
        assertEquals(steps.sortedDescending(), steps)
        assertTrue(steps.first() > 1 && steps.last() < 0.2, "$steps")
        // порог вдвое выше — сеть дрожит, и те же миллисекунды значат меньше
        assertTrue(raiseCare(20.0, 160.0, 3_000) > raiseCare(20.0, 80.0, 3_000))
        assertEquals(steps.first(), raiseCare(-5.0, 80.0, 3_000))
        assertEquals(1.0, raiseCare(0.0, 80.0, 900), "на узкой сети смелее обычного не растём")
    }
}
