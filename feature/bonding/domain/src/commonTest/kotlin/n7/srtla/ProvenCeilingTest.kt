package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrController
import n7.srtla.abr.AbrSample
import n7.srtla.abr.WireRate
import n7.srtla.abr.abrController
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Битрейт против настоящего потока: кодер даёт не то, что задано, а сеть бывает уже минимума. */
class ProvenCeilingTest {
    private val auto = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000, floorKbps = 150, extraKbps = 200)

    /** Канал с очередью без дна. Что не успело за полторы секунды, libsrt выбрасывает — и считает доставленным. */
    private class Net(config: AbrConfig) {
        val abr: AbrController = abrController(config).also { it.reset(config.startKbps) }
        var target = config.startKbps
        var capacityKbps = 10_000.0
        var encoder: (Int) -> Double = { it * 1.1 + 200 }
        private var queueKbit = 0.0
        private var nanos = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        private var drops = 0
        var held = 0
        var loss = 0
        val targets = ArrayList<Int>()
        val queueMs get() = if (capacityKbps == 0.0) queueKbit else queueKbit * 1_000 / capacityKbps

        fun run(seconds: Double) = repeat((seconds * 5).toInt()) {
            queueKbit += encoder(target) * 0.2
            val sent = min(queueKbit, capacityKbps * 0.2)
            queueKbit -= sent
            delivered += sent * 125
            val extra = queueKbit - max(capacityKbps, 200.0) * 1.5
            if (extra > 0) {
                val packets = (extra * 125 / 1_360).toInt() + 1
                queueKbit -= packets * 1_360 / 125.0
                drops += packets
                delivered += packets * 1_360.0
            }
            nanos += 200_000_000L
            val rtt = 60 + queueMs.toInt().coerceAtMost(5_000)
            val decision = abr.onSample(AbrSample(nanos, rtt, rtt, delivered.toLong(), loss, drops, pktHeldTotal = held))
            target = decision.targetKbps
            targets.add(target)
        }
    }

    @Test
    fun `в темноте битрейт не растёт выше проверенного`() {
        val net = Net(auto)
        net.encoder = { 300.0 }
        net.run(60.0)
        assertTrue(net.target in 800..1_300, "${net.target}")
        // камеру открыли: дальше растём вместе с потоком
        net.encoder = { it * 1.1 + 200 }
        net.run(10.0)
        assertEquals(4_500, net.target)
    }

    @Test
    fun `хорошей сети потолок не мешает`() {
        val net = Net(auto)
        net.run(60.0)
        assertTrue(net.targets.drop(50).all { it == 4_500 }, "${net.targets.distinct()}")
    }

    @Test
    fun `сеть уже минимума — битрейт уходит ниже и возвращается`() {
        val net = Net(auto)
        net.run(10.0)
        net.capacityKbps = 600.0
        net.run(20.0)
        net.targets.clear()
        net.run(30.0)
        assertTrue(net.targets.average() in 150.0..450.0, "${net.targets.average()}")
        assertTrue(net.queueMs < 1_000, "очередь ${net.queueMs}")
        net.capacityKbps = 10_000.0
        net.run(5.0)
        assertTrue(net.target >= 800, "${net.target}")
        net.run(12.0)
        assertEquals(4_500, net.target)
    }

    @Test
    fun `минимум заданный человеком твёрдый`() {
        val net = Net(auto.copy(minKbps = 1_200, floorKbps = 1_200))
        net.run(10.0)
        net.capacityKbps = 600.0
        net.run(60.0)
        assertTrue(net.targets.min() == 1_200, "${net.targets.min()}")
    }

    @Test
    fun `короткая остановка быстро забывается`() {
        val net = Net(auto)
        net.run(10.0)
        net.capacityKbps = 0.0
        net.run(0.8)
        net.capacityKbps = 10_000.0
        net.targets.clear()
        net.run(3.0)
        assertTrue(net.targets.min() >= 600, "${net.targets}")
        assertTrue(net.target >= 1_500, "${net.targets}")
        net.run(8.0)
        assertEquals(4_500, net.target)
    }

    @Test
    fun `выброшенное буфером не считается доставленным`() {
        val net = Net(auto)
        net.run(10.0)
        net.capacityKbps = 250.0
        net.run(20.0)
        assertTrue(net.target <= 300, "${net.target}")
    }

    @Test
    fun `придержанные пакеты не потери`() {
        val net = Net(auto)
        net.run(10.0)
        net.targets.clear()
        repeat(50) {
            net.loss += 40
            net.held += 40
            net.run(0.2)
        }
        assertTrue(net.targets.all { it == 4_500 }, "${net.targets.distinct()}")
    }

    @Test
    fun `перебор кодера учитываем а простую сцену нет`() {
        val wire = WireRate(extraKbps = 200)
        repeat(100) { wire.learn(flowKbps = 300.0, meanTargetKbps = 2_000.0) }
        assertEquals(2_200.0, wire.ofTarget(2_000))
        repeat(100) { wire.learn(flowKbps = 200.0 + 2_000 * 1.15, meanTargetKbps = 2_000.0) }
        assertTrue(wire.ofTarget(2_000) in 2_350.0..2_520.0, "${wire.ofTarget(2_000)}")
        assertEquals(2_000.0, wire.toTarget(wire.ofTarget(2_000)), 0.1)
    }
}
