package n7.bondcast.memes

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoudWavTest {

    @Test
    fun `без усиления отсчёты те же и файл читается`() {
        val sound = sound(IntArray(1_000) { it * 31 % 9_000 - 4_500 })
        assertContentEquals(sound.samples(), WavSound.parse(sound.louderWav()).samples())
    }

    @Test
    fun `тихий звук становится громче ровно во столько раз`() {
        val sound = sound(tone(peak = 3_000))
        val louder = WavSound.parse(sound.louderWav(boostDb = 6.0206f)).samples()
        sound.samples().forEachIndexed { i, before -> assertTrue(abs(louder[i] - before * 2) <= 1, "отсчёт $i") }
    }

    @Test
    fun `громкие места не выходят за предел и не превращаются в треск`() {
        val loud = tone(peak = 32_767)
        val louder = WavSound.parse(sound(loud).louderWav(boostDb = 9f)).samples()
        assertTrue(louder.all { abs(it) <= 30_935 })
        // срезанная волна стояла бы на пределе по многу отсчётов подряд
        assertTrue(louder.toList().windowed(8).none { run -> run.all { abs(it) >= 30_900 } })
    }

    @Test
    fun `тихое после громкого снова усилено полностью`() {
        val sound = sound(tone(peak = 32_000) + tone(peak = 2_000))
        val louder = WavSound.parse(sound.louderWav(boostDb = 6.0206f)).samples()
        assertEquals(4_000f, louder.takeLast(2_000).maxOf(::abs).toFloat(), 8f)
    }

    @Test
    fun `самый громкий отрицательный отсчёт не переполняется`() {
        val louder = WavSound.parse(sound(IntArray(500) { -32_768 }).louderWav(boostDb = 9f)).samples()
        assertTrue(louder.all { it in -30_935..-30_900 })
    }

    private fun tone(peak: Int) = IntArray(9_600) { (sin(2 * PI * 440 * it / 48_000) * peak).toInt() }

    private fun sound(samples: IntArray): WavSound {
        val pcm = ByteArray(samples.size * 2) { i -> (samples[i / 2] shr 8 * (i % 2)).toByte() }
        return WavSound.parse(wav(pcm))
    }

    private fun WavSound.samples() = IntArray(frames) { i ->
        val at = offset + i * 2
        (bytes[at].toInt() and 0xFF) or (bytes[at + 1].toInt() shl 8)
    }
}
