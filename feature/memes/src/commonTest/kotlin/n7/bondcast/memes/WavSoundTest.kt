package n7.bondcast.memes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WavSoundTest {

    @Test
    fun `находит звук за посторонними кусками`() {
        val plain = WavSound.parse(wav(100))
        assertEquals(listOf(100, 44), listOf(plain.frames, plain.offset))
        val tagged = WavSound.parse(wav(100, extra = true))
        assertEquals(listOf(100, 56), listOf(tagged.frames, tagged.offset))
    }

    @Test
    fun `длина не указана или больше файла`() {
        assertEquals(100, WavSound.parse(wav(100, dataSize = -1)).frames)
        assertEquals(100, WavSound.parse(wav(100, dataSize = 5_000)).frames)
        // половина отсчёта превратила бы остальное в шум
        assertEquals(49, WavSound.parse(wav(100, dataSize = 99)).frames)
    }

    @Test
    fun `голос телефона бывает любой частоты`() {
        val file = WavFile.parse(wav(100, rate = 22_050, channels = 2, dataSize = 199))
        // стерео по четыре байта на отсчёт, неполный отброшен
        assertEquals(listOf(22_050, 2, 44, 196), listOf(file.rate, file.channels, file.offset, file.length))
        assertFailsWith<IllegalArgumentException> { WavFile.parse(wav(10, format = 3)) }
    }

    @Test
    fun `чужой звук отвергается`() {
        val bad = listOf(
            ByteArray(0), ByteArray(100), wav(100).copyOf(20), wav(0),
            wav(10, rate = 44_100), wav(10, channels = 2), wav(10, bits = 8), wav(10, format = 3),
        )
        bad.forEach { assertFailsWith<IllegalArgumentException> { WavSound.parse(it) } }
    }
}
