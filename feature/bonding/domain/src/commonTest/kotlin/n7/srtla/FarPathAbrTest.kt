package n7.srtla

import n7.srtla.abr.AbrConfig
import n7.srtla.abr.AbrSample
import n7.srtla.abr.abrController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Автобитрейт на длинном пути: буфер полон, потому что всё в нём ещё летит, а не потому что сеть не везёт. */
class FarPathAbrTest {
    private val config = AbrConfig(minKbps = 800, maxKbps = 4_500, latencyMs = 1_000, floorKbps = 150, extraKbps = 200)
    private val abr = abrController(config).also { it.reset(config.startKbps) }
    private var nanos = 1_000_000_000_000L
    private var step = 0
    private var confirmed = 0.0
    private var losses = 0
    private var drops = 0
    private var target = config.startKbps
    private val targets = ArrayList<Int>()

    /** Сеть везёт всё, что дали, и отвечает через [rtt]. [share] — какую часть успевает подтвердить. */
    private fun run(seconds: Double, share: Double = 1.0, rtt: (Int) -> Int, buffer: (Int) -> Int = { rtt(it) + 60 }) =
        repeat((seconds * 5).toInt()) {
            step++
            nanos += 200_000_000L
            confirmed += (target * 1.1 + 200) * 0.2 * 125 * share
            target = abr.onSample(AbrSample(nanos, rtt(step), buffer(step), confirmed.toLong(), losses, drops)).targetKbps
            targets.add(target)
        }

    @Test
    fun `буфер в один rtt это не очередь`() {
        run(30.0, rtt = { 900 + it % 3 * 5 })
        assertEquals(4_500, target)
        assertTrue(targets.min() >= config.startKbps, "$targets")
    }

    @Test
    fun `заготовка rtt не снижает битрейт на старте`() {
        run(1.6, rtt = { 100 }, buffer = { it * 190 })
        assertTrue(targets.min() >= config.startKbps, "$targets")
    }

    @Test
    fun `потери на длинном пути ниже минимума не уводят`() {
        run(10.0, rtt = { 1_400 + it % 3 * 5 })
        repeat(60) {
            losses += 2
            run(1.0, rtt = { 1_400 + it % 3 * 5 })
        }
        assertTrue(targets.min() >= 800, "${targets.min()}")
        assertTrue(target < 2_000, "повтор не успевает, беречься надо: $target")
    }

    @Test
    fun `выброс дошедшего на длинном пути не снижает битрейт`() {
        run(20.0, rtt = { 700 + it % 3 * 5 })
        repeat(10) {
            drops += 5
            run(2.0, rtt = { 700 + it % 3 * 5 })
        }
        assertEquals(4_500, targets.takeLast(100).min())
    }

    @Test
    fun `ничего не подтверждено а буфер выбрасывает это забитая сеть`() {
        repeat(25) {
            drops += 20
            run(0.2, share = 0.0, rtt = { 300 + it * 150 }, buffer = { 1_500 })
        }
        assertTrue(target < 800, "$targets")
    }
}
