package n7.bondcast.stream

import android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import n7.srtla.abr.encoderAskKbps
import kotlin.concurrent.Volatile

/**
 * Заставляет кодер слушаться битрейта.
 *
 * В обычном режиме (VBR) система с Android 12 бережёт качество и не даёт кодеру сжимать сильнее некоторого предела.
 * На прогулке 20.12.2026 он при заданных 150 кбит/с выдавал около трёх мегабит, и картинка на слабой сотовой развалилась
 * на пять минут. Верхняя граница квантователя, запрет этой заботы и свои ключи Qualcomm не помогают (проверено на A024), а
 * постоянный битрейт (CBR) — да: 300–500 кбит/с на ходу, и отзывается он за четверть секунды. Режим задают только при
 * настройке кодера, включить его посреди эфира на слабой сети нельзя, поэтому он стоит весь эфир, а хорошую сеть от
 * потери качества бережёт [encoderAskKbps].
 */
internal class EncoderRate {
    /** Кодер работает с постоянным битрейтом. */
    @Volatile
    private var obedient = false

    /** Сколько просить у кодера, чтобы вышел битрейт [targetKbps]. */
    fun askKbps(targetKbps: Int): Int = if (obedient) encoderAskKbps(targetKbps) else targetKbps

    /** Можно ли включить CBR на кодере, который система выберет для [mime]. Зовётся до настройки кодера. */
    fun choose(mime: String, wanted: Boolean) {
        obedient = wanted && runCatching { supportsCbr(mime) }.getOrDefault(false)
        Log.i("StreamCamera", "кодер $mime: ${if (obedient) "постоянный битрейт" else "обычный режим"}")
    }

    /** @param fallback кодер уже отказался от полной настройки: просим самое простое, что он точно умеет. */
    fun customize(format: MediaFormat, fallback: Boolean) {
        if (fallback) obedient = false
        if (obedient) format.setInteger(MediaFormat.KEY_BITRATE_MODE, BITRATE_MODE_CBR)
    }

    private fun supportsCbr(mime: String): Boolean {
        // первый в списке и есть тот, кого система берёт по умолчанию. Иначе ради CBR она выбрала бы программный
        val codec = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) } } ?: return false
        return codec.getCapabilitiesForType(mime).encoderCapabilities?.isBitrateModeSupported(BITRATE_MODE_CBR) == true
    }
}
