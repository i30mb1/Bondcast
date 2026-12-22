package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.abrController
import kotlin.math.min
import kotlin.random.Random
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
    fun `рухнувшую сеть снижаем вдвое глубже чем с обычного битрейта`() {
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
        assertTrue(first <= usual.first { it < 4_500 } * 0.6, "$high против $usual")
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

    @Test
    fun `после плохой улицы на хорошей сети ждём не дольше чем в начале эфира`() {
        for (walkSeconds in listOf(60, 180, 600)) for (seed in 1..5) {
            val net = Net(auto)
            val random = Random(seed)
            var passed = 0
            while (passed < walkSeconds) {
                net.capacityKbps = random.nextDouble(600.0, 8_000.0)
                val step = random.nextInt(2, 8)
                net.run(step)
                passed += step
            }
            net.capacityKbps = 50_000.0
            val after = net.run(60)
            val raised = after.indexOfFirst { it > 4_500 } / 5
            assertTrue(raised in 0..45, "улица $walkSeconds с, seed $seed: выше обычного через $raised с")
            assertEquals(8_000, after.last(), "улица $walkSeconds с, seed $seed")
        }
    }

    @Test
    fun `на простой сцене добавка снимается и сеть не получает прыжок`() {
        val net = Net(auto)
        net.run(60)
        assertEquals(8_000, net.target)
        val complex = net.encoder
        net.encoder = { min(1_500.0, it * 1.2) }
        net.run(3)
        net.capacityKbps = 3_000.0
        net.run(5)
        assertEquals(4_500, net.target)
        net.encoder = complex
        assertTrue(net.run(20).max() <= 4_500)
    }

    @Test
    fun `сцена снова сложная и битрейт возвращается за десяток секунд`() {
        val net = Net(auto)
        net.run(60)
        val complex = net.encoder
        net.encoder = { min(1_500.0, it * 1.2) }
        assertEquals(4_500, net.run(15).last())
        net.encoder = complex
        val back = net.run(15)
        assertEquals(8_000, back.last())
        assertTrue(back.zipWithNext { a, b -> b - a }.max() <= 800, "$back")
    }

    /** Сеть дважды споткнулась на добавке, пауза перед новой попыткой уже 40 с. Верх после срыва — 6400, четыре пятых от 8000. */
    private fun afterTwoFailures(encoder: (Int) -> Double): Net {
        val net = Net(auto)
        net.run(60)
        repeat(2) {
            assertEquals(8_000, net.target)
            net.capacityKbps = 2_000.0
            net.run(2)
            net.capacityKbps = 50_000.0
            if (it == 0) net.run(60)
        }
        net.encoder = encoder
        return net
    }

    /** 22.12.2026, 14:08:54: 8000 → 2410, цель поднималась медленно, поток был мал из-за неё, и верх на пять минут встал на 4500. */
    @Test
    fun `срыв потом медленный подъём и верх возвращается туда где сеть уже держала`() {
        val net = afterTwoFailures { it * 1.2 }
        val after = net.run(20)
        assertEquals(6_400, after.last(), "$after")
        // а выше — по-прежнему только после паузы
        assertEquals(6_400, net.run(15).max())
        assertEquals(8_000, net.run(40).last())
    }

    @Test
    fun `срыв и простая сцена — верх обычный и сложная сцена не рвёт эфир`() {
        val net = afterTwoFailures { min(1_500.0, it * 1.2) }
        assertTrue(net.run(30).max() <= 4_500, "${net.targets.takeLast(150).max()}")
        net.capacityKbps = 3_000.0
        net.encoder = { it * 1.2 }
        assertTrue(net.run(20).max() <= 4_500)
    }

    /** Споткнулись уже на обычном битрейте — добавку, как и раньше, берём только через двадцать секунд спокойствия. */
    @Test
    fun `сеть не держит и обычный битрейт — к прежнему верху не спешим`() {
        val net = afterTwoFailures { it * 1.2 }
        net.run(1)
        assertTrue(net.target in 800..4_400, "${net.target}")
        net.capacityKbps = 1_000.0
        net.run(2)
        net.capacityKbps = 50_000.0
        assertTrue(net.run(18).max() <= 4_500, "${net.targets.takeLast(90).max()}")
    }

    /**
     * Как 22.12.2026 с 13:52 до 14:34: шесть мегабит сеть держит, а на восьми за несколько секунд рвётся. Больше половины времени эфир
     * шёл тогда на 4500.
     */
    @Test
    fun `сеть рвётся на восьми мегабитах а между срывами эфир идёт выше обычного`() {
        val means = (1..10).map { seed ->
            val net = Net(auto)
            val random = Random(seed)
            net.run(20)
            var high = 0
            var limit = 3
            repeat(1_200) {
                net.run(1)
                high = if (net.target > 7_000) high + 1 else 0
                if (high < limit) return@repeat
                high = 0
                limit = random.nextInt(1, 10)
                net.capacityKbps = 1_500.0
                net.run(random.nextInt(1, 4))
                net.capacityKbps = 50_000.0
            }
            net.targets.average()
        }
        assertTrue(means.average() > 5_600, "$means")
    }
}
