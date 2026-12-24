package n7.bondcast.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Отсчётов в секунду у динамика сцены, моно s16le. */
internal const val STAGE_RATE = 48_000
internal const val STAGE_BYTES_PER_MS = STAGE_RATE / 1_000 * 2

/**
 * Голос телефона в том же виде и той же громкости, что голос с компьютера: шаги и числа из `server/stream/voice/app/sound.py`.
 *
 * @return null — одна тишина.
 */
internal fun PhoneSound.forStage(): ByteArray? {
    if (rate !in 8_000..STAGE_RATE) return null
    val sound = FloatArray(samples.size / 2) { ((samples[it * 2].toInt() and 0xFF) or (samples[it * 2 + 1].toInt() shl 8)) / 32_768f }
    val speech = resampled(sound, rate).trimmed() ?: return null
    speech.level()
    return ByteArray(speech.size * 2).also { bytes ->
        speech.forEachIndexed { i, value ->
            val sample = (value * 32_767).roundToInt()
            bytes[i * 2] = sample.toByte()
            bytes[i * 2 + 1] = (sample shr 8).toByte()
        }
    }
}

/** Из [rate] в [STAGE_RATE]. Между отсчётами — sinc с окном Ханна: от прямых линий голос звенел бы. */
private fun resampled(sound: FloatArray, rate: Int): FloatArray {
    if (rate == STAGE_RATE) return sound
    val common = gcd(STAGE_RATE, rate)
    val up = STAGE_RATE / common
    val down = rate / common
    // сдвигов между соседними отсчётами всего up, дальше они повторяются
    val weights = Array(up) { shift -> weightsAt(shift / up.toDouble()) }
    return FloatArray((sound.size.toLong() * up / down).toInt()) { i ->
        val at = i.toLong() * down
        val first = (at / up).toInt() - REACH + 1
        val weight = weights[(at % up).toInt()]
        var sum = 0f
        // за краями тишина. Границы заранее: getOrNull заворачивал бы в объект каждое число, а их миллионы
        for (k in maxOf(0, -first)..minOf(weight.lastIndex, sound.lastIndex - first)) sum += weight[k] * sound[first + k]
        sum
    }
}

private fun weightsAt(shift: Double): FloatArray {
    val weights = DoubleArray(REACH * 2) { k ->
        val x = k - REACH + 1 - shift
        val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
        sinc * (0.5 + 0.5 * cos(PI * x / REACH))
    }
    val sum = weights.sum()
    return FloatArray(weights.size) { (weights[it] / sum).toFloat() }
}

private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

/** Без тишины по краям: она задерживает очередь. */
private fun FloatArray.trimmed(): FloatArray? {
    val quiet = quiet()
    val first = indexOfFirst { abs(it) > quiet }
    if (first < 0) return null
    val last = indexOfLast { abs(it) > quiet }
    return copyOfRange(maxOf(0, first - EDGE), minOf(size, last + EDGE)).also { cut ->
        val ramp = minOf(cut.size / 2, RAMP)
        for (i in 0 until ramp) {
            cut[i] *= i / ramp.toFloat()
            cut[cut.size - 1 - i] *= i / ramp.toFloat()
        }
    }
}

/** До средней громкости речи [TARGET]; громкие слоги мягко прижимаем, иначе из-за них вся фраза стала бы тише. */
private fun FloatArray.level() {
    val quiet = quiet()
    var power = 0.0
    var count = 0
    for (value in this) if (abs(value) > quiet) {
        power += value * value
        count++
    }
    if (count == 0) return
    val gain = TARGET / sqrt(power / count).toFloat()
    for (i in indices) {
        val value = this[i] * gain
        val over = abs(value) - KNEE
        this[i] = if (over <= 0) value else sign(value) * (KNEE + (PEAK - KNEE) * tanh(over / (PEAK - KNEE)))
    }
}

/** Тише этого — уже не речь. */
private fun FloatArray.quiet(): Float = SILENCE * (maxOfOrNull { abs(it) } ?: 0f)

/** На сколько отсчётов в каждую сторону смотрим. */
private const val REACH = 16
private const val TARGET = 0.14f
private const val PEAK = 0.89f
private const val KNEE = PEAK * 0.7f
private const val SILENCE = 0.03f

/** 60 мс: чтобы слово не обрубило. */
private const val EDGE = STAGE_RATE * 60 / 1_000

/** 5 мс: иначе слышен щелчок. */
private const val RAMP = STAGE_RATE / 200
