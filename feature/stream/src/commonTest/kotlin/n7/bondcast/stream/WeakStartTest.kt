package n7.bondcast.stream

import n7.srtla.abr.AbrConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class WeakStartTest {
    private val config = AbrConfig(minKbps = 800, maxKbps = 8_000)
    private val start = WeakStart()
    private var nowMs = 1_000_000L
    private var bytes = 0L

    private fun air(seconds: Int, kbps: Int, queueMs: Int, links: Set<Int> = CELL) = repeat(seconds * 5) {
        nowMs += 200
        bytes += kbps * 25
        start.onSample(nowMs * 1_000_000, bytes, queueMs, links)
    }

    private fun after(pauseSec: Int, links: Set<Int> = CELL, config: AbrConfig = this.config): Int {
        nowMs += pauseSec * 1_000L
        bytes = 0L
        return start.startKbps(nowMs * 1_000_000, links, config)
    }

    @Test
    fun `слабая сеть после обрыва начинает с 800`() {
        air(20, kbps = 400, queueMs = 500)
        // соединение умерло: ничего не доходит
        air(15, kbps = 0, queueMs = 5_000)
        assertEquals(800, after(30))
    }

    @Test
    fun `первое подключение с 1500`() = assertEquals(1_500, after(0))

    @Test
    fun `хорошая сеть после обрыва с 1500`() {
        air(20, kbps = 3_000, queueMs = 200)
        air(15, kbps = 0, queueMs = 5_000)
        assertEquals(1_500, after(30))
    }

    /** Лифт: сеть не везла ничего, но какой она вернётся, неизвестно. */
    @Test
    fun `мёртвая сеть ещё не слабая`() {
        air(20, kbps = 0, queueMs = 5_000)
        assertEquals(1_500, after(30))
    }

    /** Прогулка 25.12.2026: по 3G доходило по 7 кбит/с, и начинали всё равно с 1500. */
    @Test
    fun `почти мёртвая сеть слабая`() {
        air(20, kbps = 7, queueMs = 5_000)
        assertEquals(800, after(5))
    }

    @Test
    fun `мало доходит без очереди не значит слабая`() {
        air(20, kbps = 400, queueMs = 20)
        assertEquals(1_500, after(5))
    }

    @Test
    fun `сменилась сеть и начинаем с 1500`() {
        air(20, kbps = 400, queueMs = 500)
        assertEquals(1_500, after(5, links = setOf(1, 2)))
    }

    @Test
    fun `Wi-Fi ушёл и его прошлое сотовой не касается`() {
        air(20, kbps = 400, queueMs = 500, links = setOf(1, 2))
        air(3, kbps = 0, queueMs = 0)
        assertEquals(1_500, after(5))
    }

    @Test
    fun `давнюю слабость забываем`() {
        air(20, kbps = 400, queueMs = 500)
        assertEquals(1_500, after(150))
        air(20, kbps = 400, queueMs = 500)
        air(50, kbps = 1_200, queueMs = 20)
        assertEquals(1_500, after(5))
    }

    @Test
    fun `пределы человека важнее`() {
        air(20, kbps = 400, queueMs = 500)
        assertEquals(3_000, after(5, config = AbrConfig(minKbps = 3_000, maxKbps = 8_000)))
        assertEquals(600, after(0, config = AbrConfig(minKbps = 300, maxKbps = 600)))
    }

    private companion object {
        val CELL = setOf(1)
    }
}
