package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.abrController
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Битрейт выше обычного 4500: берём, пока сеть спокойна, и легко отдаём обратно. */
class CarefulTopTest {
    private val auto = AbrConfig(minKbps = 800, maxKbps = 8_000, latencyMs = 1_000, floorKbps = 150, extraKbps = 200)

    /** Канал с очередью без дна; кодер даёт на пятую часть больше заданного, как на сложной сцене. */
    private class Net(config: AbrConfig, startKbps: Int = config.startKbps) {
        val abr = abrController(config).also { it.reset(startKbps) }
        var target = startKbps
        var capacityKbps = 50_000.0
        var encoder: (Int) -> Double = { it * 1.2 }
        private var queueKbit = 0.0
        private var nanos = 1_000_000_000_000L
        private var delivered = 1_000_000.0
        val targets = ArrayList<Int>()

        fun run(seconds: Int): List<Int> {
            repeat(seconds * 5) {
                queueKbit += (encoder(target) + 200) * 0.2
                val sent = min(queueKbit, capacityKbps * 0.2)
                queueKbit -= sent
                delivered += sent * 125
                nanos += 200_000_000L
                val rtt = 60 + min(queueKbit * 1_000 / capacityKbps, 5_000.0).toInt()
                target = abr.onSample(AbrSample(nanos, rtt, rtt, delivered.toLong(), 0, 0)).targetKbps
                targets.add(target)
            }
            return targets.takeLast(seconds * 5)
        }
    }

    @Test
    fun `первые секунды эфира прежние а дальше битрейт растёт до потолка`() {
        val net = Net(auto)
        assertEquals(1_500, net.target)
        net.run(4)
        assertEquals(4_500, net.target)
        assertEquals(4_500, net.run(15).max())
        net.run(40)
        assertEquals(8_000, net.target)
    }

    @Test
    fun `растёт мелкими шагами`() {
        val net = Net(auto)
        net.run(19)
        val steps = net.run(40).zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it in 0..420 }, "${steps.max()}")
    }

    @Test
    fun `пока обычный битрейт держится с трудом выше не лезем`() {
        val net = Net(auto)
        net.capacityKbps = 4_000.0
        assertTrue(net.run(300).max() <= 4_500, "${net.targets.max()}")
    }

    @Test
    fun `сеть не тянет добавку и попытки всё реже`() {
        val net = Net(auto)
        net.capacityKbps = 7_500.0
        net.run(1_200)
        // попытка — подъём выше обычного после того как с него сошли
        val tops = net.targets.windowed(2).withIndex().filter { (_, pair) -> pair[0] > 4_500 && pair[1] < pair[0] }.map { it.index / 5 }
        assertTrue(tops.size in 2..10, "$tops")
        assertTrue(net.targets.takeLast(3_000).average() > 4_000, "${net.targets.takeLast(3_000).average()}")
    }

    @Test
    fun `рухнувшую сеть снижаем так же как с обычного битрейта`() {
        fun afterCrash(maxKbps: Int): List<Int> {
            val net = Net(auto.copy(maxKbps = maxKbps))
            net.run(60)
            assertEquals(maxKbps, net.target)
            net.capacityKbps = 1_000.0
            return net.run(3)
        }
        val usual = afterCrash(4_500)
        val high = afterCrash(8_000)
        val first = high.first { it < 8_000 }
        assertTrue(first <= usual.first { it < 4_500 } * 1.15, "$high против $usual")
    }

    @Test
    fun `новое соединение снова начинает с обычного`() {
        val net = Net(auto)
        net.run(60)
        assertEquals(8_000, net.target)
        net.abr.reset(auto.startKbps)
        net.target = auto.startKbps
        assertEquals(4_500, net.run(15).max())
    }

    @Test
    fun `низкий предел человека прежний и добавки в нём нет`() {
        val net = Net(auto.copy(maxKbps = 3_000))
        assertEquals(3_000, net.run(120).max())
    }

    @Test
    fun `автобитрейт включили посреди эфира и битрейт не прыгает`() {
        val net = Net(auto, startKbps = 8_000)
        assertEquals(8_000, net.run(30).min())
    }

    @Test
    fun `предел опустили посреди эфира`() {
        val net = Net(auto)
        net.run(60)
        net.abr.updateConfig(auto.copy(maxKbps = 5_000))
        assertTrue(net.run(5).drop(1).max() <= 5_000)
        net.abr.updateConfig(auto.copy(maxKbps = 2_000))
        assertTrue(net.run(5).drop(1).max() <= 2_000)
    }
}
