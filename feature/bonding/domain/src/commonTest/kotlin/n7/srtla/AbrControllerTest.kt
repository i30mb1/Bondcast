package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrController
import n7.srtla.abr.AbrSample
import n7.srtla.abr.abrController
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AbrControllerTest {

    private val config = AbrConfig(minKbps = 800, maxKbps = 6_000, latencyMs = 1_000)

    /** Канал с очередью: что не пролезло — копится и растит RTT, очередь длиннее 600 мс теряется. */
    private class Net(config: AbrConfig, startKbps: Int = config.maxKbps) {
        val abr: AbrController = abrController(config).also { it.reset(startKbps) }
        var target = startKbps
        var capacityKbps = 10_000
        var baseRttMs = 60
        var noiseMs = 0
        var lossPerStep = 0
        var queueMs = 0.0
        var dropped = 0

        /** Столько на самом деле даёт кодер: простая сцена легче заданного битрейта. */
        var encoderKbps = Int.MAX_VALUE
        var linkQueueMs: () -> Int = { 0 }
        var seesQueueInRtt = true
        private var now = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        private var loss = 0
        private var step = 0
        val targets = ArrayList<Int>()

        fun run(seconds: Double, lostShare: Double = 0.0, each: () -> Unit = {}) {
            repeat((seconds * 5).toInt()) { i ->
                each()
                val queueKbit = queueMs * capacityKbps / 1_000 + min(target, encoderKbps) * 0.2
                val sent = min(queueKbit, capacityKbps * 0.2)
                queueMs = (queueKbit - sent) * 1_000 / capacityKbps
                if (queueMs > 600) {
                    dropped++
                    loss += 20
                    queueMs = 600.0
                }
                delivered += sent * 125
                loss += lossPerStep
                val noise = if (noiseMs == 0) 0 else (step++ * 37) % noiseMs
                now += 200_000_000L
                val rtt = baseRttMs + (if (seesQueueInRtt) queueMs.toInt() else 0) + noise
                target = abr.onSample(
                    AbrSample(
                        now, rtt, rtt + step % 3, delivered.toLong(), loss, 0,
                        linkQueueMs = linkQueueMs(),
                        lostShare = if (i == 0) lostShare else 0.0,
                    ),
                ).targetKbps
                targets.add(target)
            }
        }
    }

    @Test
    fun holdsMaxOnCalmNetwork() {
        val net = Net(config)
        net.noiseMs = 50
        net.run(60.0)
        assertTrue(net.targets.all { it == 6_000 }, "${net.targets.distinct()}")
    }

    @Test
    fun startsLowAndRampsUpFast() {
        val net = Net(config, config.startKbps)
        assertEquals(1_500, config.startKbps)
        net.run(4.0)
        // выше обычного битрейта — не сразу, см. CarefulTopTest
        assertEquals(4_500, net.target)
    }

    @Test
    fun sharpDropIsCaughtBeforeQueueOverflows() {
        val net = Net(config)
        net.run(5.0)
        net.capacityKbps = 2_000
        net.run(1.0)
        assertTrue(net.target <= 2_000, "через секунду ${net.target}")
        net.run(3.0)
        assertTrue(net.queueMs < 100, "очередь ${net.queueMs}")
        assertTrue(net.dropped <= 1, "потерь ${net.dropped}")
    }

    @Test
    fun staysNearCapacityWithoutSwings() {
        val net = Net(config)
        net.run(5.0)
        net.capacityKbps = 3_000
        net.run(10.0)
        net.targets.clear()
        net.run(60.0)
        assertTrue(net.targets.average() > 2_100, "в среднем ${net.targets.average()}")
        assertTrue(net.targets.max() < 3_900, "пик ${net.targets.max()}")
        assertTrue(net.targets.min() > 1_000, "дно ${net.targets.min()}")
        assertEquals(0, net.dropped)
    }

    @Test
    fun recoversWhenNetworkReturns() {
        val net = Net(config)
        net.run(5.0)
        net.capacityKbps = 1_500
        net.run(10.0)
        net.capacityKbps = 10_000
        net.run(12.0)
        assertEquals(4_500, net.target)
    }

    @Test
    fun randomLossAloneIsNotCongestion() {
        val net = Net(config)
        net.run(2.0)
        // 2,5 % пакетов: потери без роста задержки
        net.lossPerStep = 3
        net.run(20.0)
        assertEquals(6_000, net.target)
    }

    @Test
    fun heavyLossCutsNoMoreThanInHalf() {
        val net = Net(config)
        net.run(2.0)
        net.lossPerStep = 40
        net.run(20.0)
        assertEquals(3_000, net.target)
    }

    @Test
    fun slowerPathIsNotCongestion() {
        val net = Net(config)
        net.run(5.0)
        net.baseRttMs = 250
        net.run(5.0)
        // на добавке первый шаг вниз вдвое глубже, и отличить новый путь от очереди сразу нельзя
        assertTrue(net.targets.min() > 1_300, "просело до ${net.targets.min()}")
        net.run(10.0)
        assertTrue(net.target >= 4_500, "${net.target}")
    }

    @Test
    fun lostLinkCutsItsShareAtOnce() {
        val net = Net(config)
        net.run(5.0)
        net.run(0.2, lostShare = 0.5)
        // половина обычного битрейта, а не того, на котором споткнулись
        assertEquals(2_250, net.target)
    }

    @Test
    fun lostLinkIsNotForgottenInASecond() {
        val net = Net(config)
        net.capacityKbps = 7_000
        net.run(5.0)
        net.capacityKbps = 3_600
        net.run(0.2, lostShare = 0.5)
        net.targets.clear()
        net.run(6.0)
        assertTrue(net.targets.max() < 4_200, "прыжок до ${net.targets.max()}")
    }

    @Test
    fun simpleSceneIsCutFromRealFlow() {
        val net = Net(config)
        net.encoderKbps = 2_000
        net.run(5.0)
        net.capacityKbps = 1_200
        net.run(1.0)
        assertTrue(net.target <= 1_200, "через секунду ${net.target}")
    }

    @Test
    fun queueInLinkIsSeenWhenRttIsBlind() {
        val net = Net(config)
        net.seesQueueInRtt = false
        net.linkQueueMs = { net.queueMs.toInt() }
        net.run(5.0)
        net.capacityKbps = 2_000
        net.run(1.0)
        assertTrue(net.target <= 2_000, "через секунду ${net.target}")
    }

    @Test
    fun steppedDropDoesNotJumpBack() {
        val net = Net(config)
        net.run(5.0)
        for (capacity in listOf(5_000, 3_000, 1_500)) {
            net.capacityKbps = capacity
            net.run(1.0)
        }
        net.targets.clear()
        net.run(10.0)
        assertTrue(net.targets.max() < 2_500, "прыжок до ${net.targets.max()}")
    }

    @Test
    fun complexSceneAfterSimpleIsCaughtQuickly() {
        val net = Net(config)
        net.capacityKbps = 2_500
        net.encoderKbps = 1_500
        net.run(10.0)
        net.encoderKbps = Int.MAX_VALUE
        net.run(4.0)
        net.targets.clear()
        net.run(10.0)
        assertTrue(net.targets.max() < 3_300, "прыжок до ${net.targets.max()}")
    }

    @Test
    fun newPathIsForgivenWhenLinksStillRememberOldOne() {
        val net = Net(config)
        var shift = 0
        net.linkQueueMs = { net.queueMs.toInt() + shift }
        net.run(5.0)
        net.baseRttMs = 260
        shift = 200
        net.run(5.0)
        net.targets.clear()
        net.run(10.0)
        assertTrue(net.targets.min() > 2_500, "просело до ${net.targets.min()}")
    }

    @Test
    fun lostLinkIsNotMissedWithGarbageSample() {
        val abr = abrController(config).also { it.reset(6_000) }
        repeat(20) { i -> abr.onSample(AbrSample((i + 1) * 200_000_000L, 60, 80, 1_000_000L + i * 150_000L, 0, 0)) }
        abr.onSample(AbrSample(4_200_000_000L, 60, -5, 4_000_000L, 0, 0, lostShare = 0.5))
        val d = abr.onSample(AbrSample(4_400_000_000L, 60, 80, 4_150_000L, 0, 0))
        assertTrue(d.targetKbps <= 3_100, "${d.targetKbps}")
    }

    @Test
    fun singleSpikesAreNotCongestion() {
        val net = Net(config)
        var i = 0
        net.run(60.0) { net.baseRttMs = if (i++ % 15 == 14) 210 else 60 }
        assertTrue(net.targets.average() > 5_000, "в среднем ${net.targets.average()}")
    }

    @Test
    fun evenJitterIsNotCongestion() {
        val net = Net(config)
        net.noiseMs = 150
        net.run(60.0)
        assertTrue(net.targets.average() > 4_500, "в среднем ${net.targets.average()}")
    }

    @Test
    fun fullQueueAtMinimumIsNotNewNorm() {
        val net = Net(config)
        net.run(5.0)
        net.capacityKbps = 850
        net.run(10.0)
        net.targets.clear()
        net.run(60.0)
        assertTrue(net.targets.max() < 1_500, "прыжок до ${net.targets.max()}")
    }

    @Test
    fun steadyToleratedLossDoesNotFreezeGrowth() {
        val net = Net(config, config.startKbps)
        net.run(90.0) { net.lossPerStep = (net.target * 0.2 * 125 / 1_360 * 0.07).toInt() }
        assertEquals(6_000, net.target)
    }

    @Test
    fun unevenHeavyLossStopsAtHalf() {
        val net = Net(AbrConfig(minKbps = 500, maxKbps = 2_000, latencyMs = 1_000))
        net.run(2.0)
        var i = 0
        net.run(60.0) { net.lossPerStep = if (i++ / 5 % 2 == 0) 5 else 1 }
        assertTrue(net.targets.min() >= 1_000, "дно ${net.targets.min()}")
    }

    @Test
    fun movedLimitsKeepKnowledgeOfNetwork() {
        val net = Net(config)
        net.run(5.0)
        net.capacityKbps = 2_000
        net.run(0.6)
        net.abr.updateConfig(config.copy(maxKbps = 5_500))
        net.run(0.6)
        assertTrue(net.target <= net.capacityKbps, "${net.target} в сеть на ${net.capacityKbps}")
    }

    @Test
    fun frozenRttWithGrowingBufferKeepsCutting() {
        val abr = abrController(config).also { it.reset(6_000) }
        var now = 1_000_000_000L
        var delivered = 1_000_000L
        fun sample(rtt: Int, buffer: Int, bytes: Long): Int {
            now += 200_000_000L
            delivered += bytes
            return abr.onSample(AbrSample(now, rtt, buffer, delivered, 0, 0)).targetKbps
        }
        repeat(20) { sample(60, 60, 150_000) }
        // одному замеру не верим, второй подтверждает
        sample(200, 250, 100_000)
        val first = sample(220, 300, 100_000)
        assertTrue(first < 6_000)
        // подтверждения встали: RTT тот же, доставки нет, буфер растёт вместе с часами
        val second = sample(220, 500, 0)
        assertTrue(second < first, "$second после $first")
    }

    @Test
    fun garbageSampleIsIgnored() {
        val abr = abrController(config).also { it.reset(6_000) }
        val d = abr.onSample(AbrSample(1, rttMs = 60, sndBufferMs = -1_827, deliveredBytesTotal = 1_000, pktLossTotal = 0, pktDropTotal = 0))
        assertFalse(d.changed)
        assertEquals(6_000, d.targetKbps)
    }

    @Test
    fun repeatedSnapshotIsNotAStall() {
        val abr = abrController(config).also { it.reset(6_000) }
        repeat(50) { i ->
            // на iOS один снимок статистики может прочитаться дважды
            val n = i / 2
            val d = abr.onSample(AbrSample((i + 1) * 200_000_000L, 60 + n % 2, 80, 1_000_000L + n * 300_000L, 0, 0))
            assertEquals(6_000, d.targetKbps)
        }
    }

    @Test
    fun newConnectionDoesNotLookLikeCongestion() {
        val net = Net(config)
        net.run(5.0)
        val abr = net.abr
        val d = abr.onSample(AbrSample(Long.MAX_VALUE / 2, 60, 60, 2_000, 0, 0))
        assertEquals(6_000, d.targetKbps)
    }

    @Test
    fun neverLeavesBounds() {
        val net = Net(config)
        net.capacityKbps = 100
        net.run(20.0)
        assertEquals(800, net.target)
        net.capacityKbps = 100_000
        net.run(60.0)
        assertEquals(max(6_000, 800), net.target)
    }
}
