package n7.bondcast.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StageSoundTest {

    /** @param quietMs тишина с обеих сторон. */
    private fun tone(rate: Int, ms: Int = 1_000, peak: Double = 3_000.0, quietMs: Int = 0): PhoneSound {
        val quiet = rate * quietMs / 1_000
        val samples = IntArray(rate * ms / 1_000 + quiet * 2) { i ->
            if (i < quiet || i >= quiet + rate * ms / 1_000) 0 else (sin(2 * PI * 440 * (i - quiet) / rate) * peak).roundToInt()
        }
        return PhoneSound(ByteArray(samples.size * 2) { (samples[it / 2] shr 8 * (it % 2)).toByte() }, rate)
    }

    private fun ByteArray.samples() = IntArray(size / 2) { (this[it * 2].toInt() and 0xFF) or (this[it * 2 + 1].toInt() shl 8) }

    @Test
    fun `из любой частоты та же длина и та же нота`() {
        for (rate in listOf(16_000, 22_050, 24_000, 44_100, 48_000)) {
            val sound = assertNotNull(tone(rate).forStage()).samples()
            assertEquals(48_000f, sound.size.toFloat(), 200f, "$rate")
            val rises = (1 until sound.size).count { sound[it - 1] < 0 && sound[it] >= 0 }
            assertEquals(440f, rises.toFloat(), 2f, "$rate")
            // чистая волна: соседние гребни одной высоты
            val middle = sound.copyOfRange(10_000, 38_000)
            val peak = middle.maxOf(::abs)
            assertTrue(middle.toList().chunked(500).all { it.maxOf(::abs) > peak * 0.99 }, "$rate")
        }
    }

    @Test
    fun `громкость как у голоса с компьютера`() {
        for (peak in listOf(300.0, 3_000.0, 32_000.0)) {
            val sound = assertNotNull(tone(24_000, peak = peak).forStage()).samples()
            val level = sqrt(sound.sumOf { it.toDouble() * it } / sound.size) / 32_767
            assertEquals(0.14, level, 0.005, "$peak")
        }
    }

    @Test
    fun `громкий слог прижат а не срезан`() {
        val quiet = tone(24_000, ms = 3_000, peak = 1_000.0)
        val loud = tone(24_000, ms = 60, peak = 30_000.0)
        val sound = assertNotNull(PhoneSound(quiet.samples + loud.samples, 24_000).forStage()).samples()
        assertTrue(sound.maxOf(::abs) in 20_500..29_163, "${sound.maxOf(::abs)}")
    }

    @Test
    fun `тишину по краям убираем а от одной тишины ничего не остаётся`() {
        val sound = assertNotNull(tone(24_000, quietMs = 700).forStage())
        assertEquals(48_000f + 2 * 2_880, sound.size / 2f, 200f)
        assertNull(PhoneSound(ByteArray(48_000), 24_000).forStage())
        assertNull(PhoneSound(ByteArray(0), 24_000).forStage())
        assertNull(tone(96_000).forStage())
    }
}
