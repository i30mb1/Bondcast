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
internal class EncoderRate(private val supportsCbr: (mime: String) -> Boolean = ::encoderSupportsCbr) {
    private var wanted = false

    /**
     * Кодер работает с постоянным битрейтом. Меняется только вместе с самим кодером: StreamPack оставляет прежний, если настройка
     * та же, и решай это [choose] — после переподключения запасной кодер, настроенный по-простому, снова считался бы послушным, а
     * ему на слабой сети просьба с запасом стоила бы вдвое больше заданного.
     */
    @Volatile
    private var obedient = false

    /** Кодер настроен с постоянным битрейтом: свои кодеры другого размера настраиваются так же, см. [LiveResize]. */
    val isObedient: Boolean get() = obedient

    /**
     * Сколько просить у кодера, чтобы вышел битрейт [targetKbps]; [qualityExtra] — надбавка от автобитрейта, [limitKbps] — предел,
     * заданный человеком.
     */
    fun askKbps(targetKbps: Int, qualityExtra: Double, limitKbps: Int): Int =
        if (obedient) encoderAskKbps(targetKbps, qualityExtra, limitKbps) else targetKbps

    /** Можно ли включить CBR на кодере, который система выберет для [mime]. Зовётся до настройки кодера. */
    fun choose(mime: String, wanted: Boolean) {
        this.wanted = wanted && runCatching { supportsCbr(mime) }.getOrDefault(false)
    }

    /** @param fallback кодер уже отказался от полной настройки: просим самое простое, что он точно умеет. */
    fun customize(format: MediaFormat, fallback: Boolean) {
        if (created(fallback)) format.setInteger(MediaFormat.KEY_BITRATE_MODE, BITRATE_MODE_CBR)
        Log.i("StreamCamera", "кодер: ${if (obedient) "постоянный битрейт" else "обычный режим"}")
    }

    /** Кодер создаётся. true — с постоянным битрейтом. */
    internal fun created(fallback: Boolean): Boolean {
        obedient = wanted && !fallback
        return obedient
    }
}

private fun encoderSupportsCbr(mime: String): Boolean {
    // первый в списке и есть тот, кого система берёт по умолчанию. Иначе ради CBR она выбрала бы программный
    val codec = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .firstOrNull { it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) } } ?: return false
    return codec.getCapabilitiesForType(mime).encoderCapabilities?.isBitrateModeSupported(BITRATE_MODE_CBR) == true
}
