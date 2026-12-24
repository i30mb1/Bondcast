package n7.bondcast.memes

/**
 * Звук мема в памяти целиком: WAV PCM s16le, моно, 48 кГц.
 *
 * @param bytes весь файл, сами отсчёты — с [offset], длиной [length] байт.
 */
internal class WavSound private constructor(val bytes: ByteArray, val offset: Int, val length: Int) {

    val frames: Int get() = length / FRAME_BYTES

    companion object {
        const val SAMPLE_RATE = 48_000
        const val FRAME_BYTES = 2

        /** Голые отсчёты, без заголовка. */
        fun of(samples: ByteArray): WavSound {
            require(samples.size >= FRAME_BYTES) { "звук пустой" }
            return WavSound(samples, 0, samples.size / FRAME_BYTES * FRAME_BYTES)
        }

        /** @throws IllegalArgumentException это не наш WAV. */
        fun parse(bytes: ByteArray): WavSound {
            val file = WavFile.parse(bytes)
            require(file.channels == 1 && file.rate == SAMPLE_RATE) { "WAV не моно 48 кГц" }
            return WavSound(bytes, file.offset, file.length)
        }
    }
}

/** WAV PCM s16le любой частоты. @param bytes весь файл, сами отсчёты — с [offset], длиной [length] байт. */
public class WavFile private constructor(
    public val bytes: ByteArray,
    public val offset: Int,
    public val length: Int,
    public val rate: Int,
    public val channels: Int,
) {

    public companion object {
        private const val SAMPLE_BYTES = 2

        /** @throws IllegalArgumentException это не WAV или звук в нём другого вида. */
        public fun parse(bytes: ByteArray): WavFile {
            require(bytes.size >= 12 && bytes.tag(0) == "RIFF" && bytes.tag(8) == "WAVE") { "не WAV" }
            var at = 12
            var rate = 0
            var channels = 0
            while (at + 8 <= bytes.size) {
                val tag = bytes.tag(at)
                val size = bytes.u32le(at + 4)
                val body = at + 8
                if (tag == "fmt ") {
                    require(size >= 16 && body + 16 <= bytes.size) { "WAV обрезан" }
                    require(bytes.u16le(body) == 1 && bytes.u16le(body + 14) == 16) { "WAV не PCM s16le" }
                    channels = bytes.u16le(body + 2)
                    rate = bytes.u32le(body + 4).toInt()
                }
                if (tag == "data") {
                    require(channels > 0 && rate > 0) { "WAV без описания" }
                    val frame = SAMPLE_BYTES * channels
                    // при записи потоком ffmpeg не знает длины и ставит 0xFFFFFFFF
                    val length = minOf(size, (bytes.size - body).toLong()).toInt() / frame * frame
                    require(length > 0) { "WAV пустой" }
                    return WavFile(bytes, body, length, rate, channels)
                }
                val next = body + size + size % 2
                if (next > bytes.size) break
                at = next.toInt()
            }
            throw IllegalArgumentException("в WAV нет звука")
        }

        private fun ByteArray.tag(at: Int): String = decodeToString(at, at + 4)

        private fun ByteArray.u16le(at: Int): Int = (this[at].toInt() and 0xFF) or (this[at + 1].toInt() and 0xFF shl 8)

        private fun ByteArray.u32le(at: Int): Long = u16le(at).toLong() or (u16le(at + 2).toLong() shl 16)
    }
}
