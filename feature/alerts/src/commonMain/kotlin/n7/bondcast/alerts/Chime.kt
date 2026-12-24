package n7.bondcast.alerts

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Перезвон из трёх нот вверх: PCM s16le, моно, 48 кГц. Ноты высокие — низких из динамика телефона не слышно. */
internal fun chime(): ByteArray {
    val mix = FloatArray(LENGTH_MS * PER_MS)
    NOTES.forEachIndexed { index, hertz -> ring(mix, from = index * STEP_MS * PER_MS, hertz) }
    // громкость по самому громкому месту: ноты накладываются друг на друга
    val gain = PEAK / mix.maxOf { kotlin.math.abs(it) }
    val fade = FADE_MS * PER_MS
    val samples = ByteArray(mix.size * 2)
    for (i in mix.indices) {
        val value = (mix[i] * gain * min(1f, (mix.size - 1 - i) / fade.toFloat())).roundToInt()
        samples[i * 2] = value.toByte()
        samples[i * 2 + 1] = (value shr 8).toByte()
    }
    return samples
}

/** Как удар по пластинке металлофона: основной тон и два призвука, которые гаснут раньше. */
private fun ring(mix: FloatArray, from: Int, hertz: Double) {
    for (i in from until mix.size) {
        val at = (i - from) / (PER_MS * 1000.0)
        val attack = min(1.0, at / ATTACK_S)
        val angle = 2 * PI * hertz * at
        val tone = sin(angle) * exp(-at * 5) + 0.3 * sin(angle * 2) * exp(-at * 9) + 0.12 * sin(angle * 4) * exp(-at * 16)
        mix[i] += (tone * attack).toFloat()
    }
}

/** Ля, до-диез и ми: светлое мажорное трезвучие. */
private val NOTES = listOf(880.0, 1108.73, 1318.51)

private const val PER_MS = 48
private const val LENGTH_MS = 1_300
internal const val CHIME_MS = LENGTH_MS.toLong()
private const val STEP_MS = 130

/** Без разгона и спада слышен щелчок. */
private const val ATTACK_S = 0.004
private const val FADE_MS = 150

/** −2 дБ: рядом с мемами, которые панель выравнивает, не тише и без хрипа. */
private const val PEAK = 26_000f
