package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Разбираем пакет, как это сделает сервер: поле адаптации, PES, кадр. */
class SoloTsPacketTest {

    private class Parsed(val pid: Int, val counter: Int, val clock: Long?, val streamId: Int, val pts: Long, val payload: ByteArray)

    private fun parse(p: ByteArray): Parsed {
        fun u(at: Int) = p[at].toInt() and 0xFF
        assertEquals(188, p.size)
        assertEquals(0x47, u(0))
        assertEquals(0x40, u(1) and 0xE0, "начало PES без ошибок")
        var at = 4
        var clock: Long? = null
        if (u(3) and 0x20 != 0) {
            val length = u(4)
            if (length > 0 && u(5) and 0x10 != 0) {
                val base = (u(6).toLong() shl 25) or (u(7).toLong() shl 17) or (u(8).toLong() shl 9) or (u(9).toLong() shl 1) or (u(10).toLong() shr 7)
                clock = base * 300 + ((u(10) and 1) shl 8 or u(11))
            }
            val used = if (length == 0) 0 else if (clock == null) 1 else 7
            for (i in 5 + used until 5 + length) assertEquals(0xFF, u(i), "дополнение на месте $i")
            at += 1 + length
        }
        assertEquals(listOf(0, 0, 1), listOf(u(at), u(at + 1), u(at + 2)), "начало PES")
        assertEquals(188 - at - 6, u(at + 4) shl 8 or u(at + 5), "длина PES до конца пакета")
        assertEquals(listOf(0x80, 5), listOf(u(at + 7), u(at + 8)))
        val pts = (u(at + 9).toLong() and 0x0E shl 29) or (u(at + 10).toLong() shl 22) or (u(at + 11).toLong() and 0xFE shl 14) or
            (u(at + 12).toLong() shl 7) or (u(at + 13).toLong() shr 1)
        assertEquals(listOf(0x21, 1, 1), listOf(u(at + 9) and 0xF1, u(at + 11) and 1, u(at + 13) and 1), "метки в PTS")
        return Parsed(u(1) and 0x1F shl 8 or u(2), u(3) and 0xF, clock, u(at + 3), pts, p.copyOfRange(at + 14, 188))
    }

    @Test
    fun `кадр любого размера возвращается целым`() {
        for (clock in listOf(null, 14_507_937_853L)) {
            for (size in 1..170) {
                val frame = ByteArray(size) { (it * 7).toByte() }
                if (!SoloTsPacket.fits(size, clock != null)) continue
                val packet = ByteArray(188) { 0x55 }
                SoloTsPacket.write(packet, pid = 0x101, counter = 37, SoloTsPacket.AUDIO_STREAM, ptsUs = 14_507_944_687, frame, clock)
                val parsed = parse(packet)
                assertEquals(listOf(0x101, 5, 0xC0), listOf(parsed.pid, parsed.counter, parsed.streamId))
                assertContentEquals(frame, parsed.payload, "$size байт")
                assertEquals((14_507_944_687 * 9 / 100) and 0x1FFFFFFFF, parsed.pts)
                assertEquals(clock?.let { it * 27 % ((1L shl 33) * 300) }, parsed.clock)
            }
        }
    }

    @Test
    fun `что не влезает — не берём`() {
        assertTrue(SoloTsPacket.fits(170, withClock = false))
        assertFalse(SoloTsPacket.fits(171, withClock = false))
        assertTrue(SoloTsPacket.fits(162, withClock = true))
        assertFalse(SoloTsPacket.fits(163, withClock = true))
        assertFalse(SoloTsPacket.fits(0, withClock = false))
    }

    @Test
    fun `через сутки с лишним часы переходят через ноль`() {
        val packet = ByteArray(188)
        val late = 30L * 3_600 * 1_000_000
        SoloTsPacket.write(packet, 0x100, 0, SoloTsPacket.VIDEO_STREAM, late, byteArrayOf(1), late)
        assertEquals(late * 9 / 100 - (1L shl 33), parse(packet).pts)
    }
}
