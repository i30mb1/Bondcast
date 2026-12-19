package n7.srtla

import n7.srtla.abr.AbrSample
import n7.srtla.abr.PathDelay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Где кончается путь и начинается очередь. */
class PathDelayTest {
    private val path = PathDelay()
    private var nanos = 1_000_000_000L
    private var started = false

    private fun feed(seconds: Double, queueMs: Int = 0, drops: (Int) -> Int = { 0 }, rttMs: (Int) -> Int): AbrSample {
        var last: AbrSample? = null
        repeat((seconds * 5).toInt()) { i ->
            nanos += 200_000_000L
            val sample = AbrSample(nanos, rttMs(i), rttMs(i), nanos / 1_000, 0, drops(i), linkQueueMs = queueMs)
            if (started) path.update(sample, trustMs = 600) else path.start(sample)
            started = true
            last = sample
        }
        return last!!
    }

    @Test
    fun `далёкий сервер не очередь`() {
        val last = feed(5.0) { 1_400 + it % 3 * 10 }
        assertEquals(1_400, path.rttMs)
        assertTrue(path.excess(last) <= 20)
    }

    @Test
    fun `растущая задержка остаётся очередью сколько бы ни росла`() {
        feed(5.0) { 60 + it % 3 }
        val last = feed(30.0) { 100 + it * 20 }
        assertTrue(path.rttMs <= 600, "${path.rttMs}")
        assertTrue(path.excess(last) > 2_000, "${path.excess(last)}")
    }

    @Test
    fun `задержка встала на новом месте это новый путь`() {
        feed(5.0) { 60 + it % 3 }
        val last = feed(5.0) { 800 + it % 3 * 5 }
        assertTrue(path.rttMs >= 800, "${path.rttMs}")
        assertTrue(path.excess(last) < 30, "${path.excess(last)}")
    }

    @Test
    fun `пока буфер выбрасывает новому пути не верим`() {
        feed(5.0) { 60 + it % 3 }
        val last = feed(5.0, drops = { it }) { 800 + it % 3 * 5 }
        assertTrue(path.excess(last) >= 200, "${path.excess(last)}")
    }

    @Test
    fun `заготовка libsrt не настоящая задержка`() {
        feed(2.0) { 100 }
        assertFalse(path.measured)
        val last = feed(1.0) { 1_400 }
        assertTrue(path.measured)
        assertEquals(1_400, path.rttMs)
        assertEquals(0.0, path.excess(last))
    }

    @Test
    fun `если задержка и правда сто ждём недолго`() {
        feed(7.0) { 100 }
        assertTrue(path.measured)
        assertEquals(100, path.rttMs)
    }

    @Test
    fun `застывшая задержка значит сеть встала`() {
        feed(5.0) { 600 + it % 3 }
        assertFalse(path.frozen(nanos))
        feed(1.6) { 600 }
        assertTrue(path.frozen(nanos))
    }
}
