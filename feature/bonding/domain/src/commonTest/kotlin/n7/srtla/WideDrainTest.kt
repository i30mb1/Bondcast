package n7.srtla

import n7.srtla.abr.AbrSample
import n7.srtla.abr.WideDrain
import kotlin.test.Test
import kotlin.test.assertEquals

/** Сеть замерла или узкая: видно по тому, как быстро она увозит очередь после снижения. */
class WideDrainTest {
    private val drain = WideDrain()
    private var nanos = 1_000_000_000_000L
    private var bytes = 1_000_000L
    private var lost = 0

    /** Замеры раз в 200 мс с доставкой [kbps]; сколько раз сеть признали широкой. */
    private fun run(vararg kbps: Int, newLosses: Int = 0): Int = kbps.count {
        nanos += 200_000_000L
        bytes += it * 25
        lost += newLosses
        drain.onSample(AbrSample(nanos, 60, 60, bytes, lost, 0), needKbps = 6_000.0)
    }

    @Test
    fun `замершая сеть разом увозит очередь и считается широкой один раз`() {
        run(5_000, 5_000, 0, 0)
        drain.onCut(nanos)
        assertEquals(1, run(0, 0, 20_000, 10_000, 8_000, 20_000, 20_000, 20_000))
    }

    @Test
    fun `узкая сеть увозит не быстрее чем захлебнулась`() {
        run(5_000, 5_000, 5_000)
        drain.onCut(nanos)
        assertEquals(0, run(*IntArray(30) { 5_000 }))
    }

    /** Подтверждения ждали потерянный пакет и пришли разом: доставка в эти полсекунды втрое выше настоящей. */
    @Test
    fun `закрытая дыра за широкую сеть не сходит`() {
        run(5_000, 5_000)
        drain.onCut(nanos)
        assertEquals(0, run(0, newLosses = 1) + run(0, 0, 20_000, 5_000, 5_000, 5_000))
    }

    @Test
    fun `без снижения и через пять секунд после него не смотрим`() {
        assertEquals(0, run(*IntArray(10) { 20_000 }))
        drain.onCut(nanos)
        run(*IntArray(25) { 1_000 })
        assertEquals(0, run(*IntArray(10) { 20_000 }))
    }

    @Test
    fun `новое соединение прежнего снижения не помнит`() {
        run(5_000, 5_000)
        drain.onCut(nanos)
        drain.reset()
        assertEquals(0, run(*IntArray(10) { 20_000 }))
    }
}
