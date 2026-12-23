package n7.bondcast.stream

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SoundClockTest {
    private val clock = SoundClock(RATE)

    @Test
    fun `метка куска это время его первого отсчёта`() {
        // начало записи в 5 с, снято 1792 отсчёта, прочитан первый кусок
        assertEquals(5_000_000, clock.next(CHUNK, mark(1_792), START + nanos(1_792)))
        assertEquals(5_000_000 + us(1_024), clock.next(CHUNK, mark(2_688), START + nanos(2_688)), 1)
    }

    /** Начало прогулки 23.12.2026, время из журнала. StreamPack поставил первому куску 104 595 мкс, хотя звук снят на 40,6 мс раньше. */
    @Test
    fun `первые куски прогулки`() {
        val second = 16_554_000_000L
        assertEquals(second + 63_960, clock.next(CHUNK, SoundMark(1_792, (second + 104_595) * 1_000), (second + 105_000) * 1_000), 1)
        assertEquals(second + 63_960 + us(1_024), clock.next(CHUNK, SoundMark(2_688, (second + 125_000) * 1_000), (second + 125_500) * 1_000), 1)
    }

    /** Микрофон отдаёт по 896 отсчётов, кодер берёт по 1024: свежий отсчёт то ближе к куску, то дальше, а метка идёт ровно. */
    @Test
    fun `порции микрофона не совпадают с кусками а метки идут ровно`() {
        val shifts = play(500).map { it.stamp - it.truth }
        assertTrue(shifts.all { abs(it) <= 1 }, "сдвиги $shifts")
    }

    /** Так считает StreamPack: от этого звук и отставал. */
    @Test
    fun `время самого свежего отсчёта опаздывает до 41 миллисекунды`() {
        val late = play(500).maxOf { it.newest - it.truth }
        assertEquals(40_634, late, 2)
    }

    @Test
    fun `опоздавший ответ системы метку не двигает`() {
        val shifts = play(500, lateNanos = { if (it % 7 == 3) 15_000_000 else 0 }).map { it.stamp - it.truth }
        assertTrue(shifts.all { abs(it) <= 1 }, "сдвиги $shifts")
    }

    @Test
    fun `часы микрофона спешат и метки идут за ними`() {
        // 100 миллионных: за час набегает треть секунды
        val shifts = play(155_000, slow = 1.0001).map { it.stamp - it.truth }
        assertTrue(shifts.all { it in -110..110 }, "сдвиги ${shifts.min()}..${shifts.max()}")
    }

    @Test
    fun `система не ответила и остаются часы`() {
        assertEquals(5_000_000, clock.next(CHUNK, null, START + nanos(CHUNK.toLong())), 1)
        assertEquals(5_000_000 + us(1_024), clock.next(CHUNK, null, START + nanos(2_048) + 3_000_000), 1)
    }

    @Test
    fun `ответ с чужим счётом отсчётов не годится`() {
        val now = START + nanos(CHUNK.toLong())
        assertEquals(5_000_000, clock.next(CHUNK, SoundMark(frames = 10_000_000, nanos = now), now), 1)
        assertEquals(5_000_000 + us(1_024), clock.next(CHUNK, SoundMark(frames = 0, nanos = 0), now + nanos(1_024)), 1)
    }

    @Test
    fun `после потери отсчётов метки догоняют за секунду`() {
        // система выбросила 100 мс звука, счёт отсчётов этого не заметил
        val shifts = play(300, lostNanos = { if (it >= 100) 100_000_000 else 0 }).map { it.stamp - it.truth }
        assertTrue(shifts.drop(100 + 43).all { abs(it) <= 1 })
        assertTrue(shifts.take(100).all { abs(it) <= 1 })
    }

    @Test
    fun `метки всегда растут`() {
        val stamps = play(
            400,
            lateNanos = { listOf(0L, 40_000_000, 3_000_000, 0, 90_000_000)[it % 5] },
            answers = { it % 11 > 4 },
            lostNanos = { if (it >= 200) 60_000_000 else 0 },
        ).map { it.stamp }
        assertTrue(stamps.zipWithNext().all { (a, b) -> b > a })
    }

    private class Chunk(val stamp: Long, val truth: Long, val newest: Long)

    /** Запись, из которой кусок забирают, как только он набрался. */
    private fun play(
        chunks: Int,
        slow: Double = 1.0,
        lateNanos: (Int) -> Long = { 0 },
        lostNanos: (Int) -> Long = { 0 },
        answers: (Int) -> Boolean = { true },
    ): List<Chunk> = List(chunks) { i ->
        fun at(frames: Long) = START + (nanos(frames) * slow).toLong() + lostNanos(i)
        val before = i * CHUNK.toLong()
        val captured = (before + CHUNK + BURST - 1) / BURST * BURST
        val seen = SoundMark(captured, at(captured) + lateNanos(i)).takeIf { answers(i) }
        val stamp = clock.next(CHUNK, seen, at(captured) + lateNanos(i) + 500_000)
        Chunk(stamp, truth = at(before) / 1_000, newest = at(captured) / 1_000)
    }

    private fun mark(frames: Long) = SoundMark(frames, START + nanos(frames))

    private fun assertEquals(expected: Long, actual: Long, tolerance: Long) =
        assertTrue(abs(expected - actual) <= tolerance, "ждали $expected, вышло $actual")

    private companion object {
        const val RATE = 44_100
        const val CHUNK = 1_024
        const val BURST = 896
        const val START = 5_000_000_000L

        fun nanos(frames: Long): Long = frames * 1_000_000_000 / RATE
        fun us(frames: Long): Long = nanos(frames) / 1_000
    }
}
