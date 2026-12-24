package n7.bondcast.memes

import okio.FileSystem
import okio.SYSTEM
import okio.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull

class FrameRingTest {

    private val decoder = FakeDecoder()
    private val ring = FrameRing(320, 180) { decoder.blank(320, 180) }

    private fun shown(positionMs: Long): String? = ring.acquire(positionMs)?.let { slot ->
        (slot.picture as FakePicture).content.also { ring.release(slot) }
    }

    private fun feeding(pack: Pack, block: (FrameFeeder) -> Unit) {
        val path = tempDir()
        try {
            FileSystem.SYSTEM.write(path) { write(pack.bytes()) }
            FileSystem.SYSTEM.openReadOnly(path).use { block(FrameFeeder(it, FramePack.parse(it), ring, decoder)) }
        } finally {
            FileSystem.SYSTEM.delete(path)
        }
    }

    @Test
    fun `четыре кадра наперёд и дальше по кругу`() = feeding(Pack()) { feeder ->
        assertNull(shown(0))
        repeat(4) { assertEquals(0, feeder.feed(0)) }
        // места нет — ждать, пока сменится кадр на экране
        assertEquals(100, feeder.feed(0))
        assertEquals(listOf("k0", "k0", "k1", "k2", "k0"), listOf(0L, 99L, 100L, 299L, 300L).map(::shown))
        assertEquals(0, feeder.feed(150))
        assertEquals("k1", shown(400))
        assertEquals("k1", shown(150))
        assertEquals(4, decoder.blanks)
    }

    @Test
    fun `не успели — прошлый кадр а опоздавшие пропускаются`() = feeding(Pack()) { feeder ->
        feeder.feed(0)
        assertEquals("k0", shown(250))
        feeder.feed(250)
        assertEquals("k2", shown(250))
        assertEquals(listOf("k0", "k2"), decoder.decoded)
    }

    @Test
    fun `кадр который рисуют не перезаписывается`() = feeding(Pack()) { feeder ->
        repeat(4) { feeder.feed(0) }
        val drawn = assertNotNull(ring.acquire(0))
        // два потока камеры могут рисовать один кадр
        assertEquals(drawn, ring.acquire(0))
        ring.release(drawn)
        assertEquals(1, feeder.feed(100).coerceAtMost(1))
        assertEquals("k0", (drawn.picture as FakePicture).content)
        ring.release(drawn)
        assertEquals(0, feeder.feed(100))
        assertEquals("k1", (drawn.picture as FakePicture).content)
        assertNotSame(drawn, ring.acquire(100))
    }

    @Test
    fun `картинка распаковывается один раз`() = feeding(Pack(steps = listOf(5_000 to 0), frames = listOf("k0".encodeToByteArray()))) { feeder ->
        assertEquals(0, feeder.feed(0))
        assertEquals(FrameFeeder.NEVER, feeder.feed(9_000))
        assertEquals("k0", shown(9_000))
        assertEquals(1, decoder.decoded.size)
    }

    @Test
    fun `битый кадр в середине — на экране прошлый`() =
        feeding(Pack(frames = listOf("k0", "x1", "k2").map { it.encodeToByteArray() })) { feeder ->
            feeder.feed(0)
            assertEquals(100, feeder.feed(0))
            feeder.feed(0)
            assertEquals(listOf("k0", "k0", "k2"), listOf(0L, 150L, 200L).map(::shown))
        }

    @Test
    fun `битый первый кадр — картинки нет`() =
        feeding(Pack(frames = listOf("x0", "k1", "k2").map { it.encodeToByteArray() })) { feeder ->
            assertFailsWith<IllegalArgumentException> { feeder.feed(0) }
        }
}
