package n7.bondcast.memes

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Тот же звук отдельным WAV-файлом, громче на [boostDb] дБ. Нужен там, где громкость телефона менять нельзя (iPhone).
 *
 * Пики не срезаются, а плавно придавливаются: усиление заранее опускается перед громким местом и потом возвращается.
 */
internal fun WavSound.louderWav(boostDb: Float = 0f): ByteArray {
    val out = ByteArray(HEADER + length)
    header(out, length)
    if (boostDb <= 0f) {
        bytes.copyInto(out, HEADER, offset, offset + length)
        return out
    }
    val gain = gains(10f.pow(boostDb / 20f))
    for (i in 0 until frames) {
        val louder = (sample(i) * gain[i]).roundToInt().coerceIn(-32768, 32767)
        out[HEADER + i * 2] = louder.toByte()
        out[HEADER + i * 2 + 1] = (louder shr 8).toByte()
    }
    return out
}

/**
 * Усиление на каждый отсчёт: [target], а у громких мест — сколько влезает, с плавным входом и выходом.
 *
 * Считаем по кускам, и каждый смотрит на соседей: иначе усиление успевало бы подрасти между гребнями одной волны и мяло бы её.
 */
private fun WavSound.gains(target: Float): FloatArray {
    val fits = FloatArray((frames + BLOCK - 1) / BLOCK) { block ->
        var peak = 1
        for (i in block * BLOCK until minOf(frames, (block + 1) * BLOCK)) peak = maxOf(peak, abs(sample(i)))
        minOf(target, CEILING / peak)
    }
    val gain = FloatArray(frames) { i ->
        val block = i / BLOCK
        minOf(fits[maxOf(0, block - 1)], fits[block], fits[minOf(fits.lastIndex, block + 1)])
    }
    for (i in gain.size - 2 downTo 0) gain[i] = minOf(gain[i], gain[i + 1] + target / ATTACK_SAMPLES)
    for (i in 1 until gain.size) gain[i] = minOf(gain[i], gain[i - 1] + target / RELEASE_SAMPLES)
    return gain
}

private fun WavSound.sample(i: Int): Int {
    val at = offset + i * WavSound.FRAME_BYTES
    return (bytes[at].toInt() and 0xFF) or (bytes[at + 1].toInt() shl 8)
}

private fun header(out: ByteArray, length: Int) {
    "RIFF".encodeToByteArray().copyInto(out, 0)
    out.le32(4, HEADER - 8 + length)
    "WAVEfmt ".encodeToByteArray().copyInto(out, 8)
    out.le32(16, 16)
    // PCM, один канал
    out.le32(20, 1 or (1 shl 16))
    out.le32(24, WavSound.SAMPLE_RATE)
    out.le32(28, WavSound.SAMPLE_RATE * WavSound.FRAME_BYTES)
    out.le32(32, WavSound.FRAME_BYTES or (16 shl 16))
    "data".encodeToByteArray().copyInto(out, 36)
    out.le32(40, length)
}

private fun ByteArray.le32(at: Int, value: Int) {
    for (i in 0..3) this[at + i] = (value shr 8 * i).toByte()
}

private const val HEADER = 44

/** На полдецибела ниже предела. */
private const val CEILING = 30_934f

/** 5 мс при 48 кГц: полволны самого низкого звука, который слышно из телефона. */
private const val BLOCK = 240

/** 5 мс и 80 мс. */
private const val ATTACK_SAMPLES = 240
private const val RELEASE_SAMPLES = 3_840
