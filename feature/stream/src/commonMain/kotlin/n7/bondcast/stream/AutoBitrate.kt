package n7.bondcast.stream

import n7.bondcast.settings.StreamSettings
import n7.srtla.abr.AbrConfig
import kotlin.math.min

/** Минимум не трогали: ниже него в автоматическом режиме опускаться можно. */
internal fun isAutoMinBitrate(minKbps: Int): Boolean = minKbps == StreamSettings().minVideoBitrateKbps

/**
 * Границы автобитрейта из настроек.
 *
 * Минимум по умолчанию — не воля человека, а граница приличной картинки. Когда сеть не тянет и его, держаться за него
 * нельзя: опаздывает всё, и звук тоже. Поэтому автоматика спускается до [AUTO_FLOOR_KBPS]. А минимум, который человек
 * поставил сам, твёрдый: он решил, что хуже показывать не хочет.
 */
internal fun abrConfig(minKbps: Int, maxKbps: Int, latencyMs: Int): AbrConfig {
    val low = min(minKbps, maxKbps)
    return AbrConfig(
        minKbps = low,
        maxKbps = maxKbps,
        latencyMs = latencyMs,
        floorKbps = if (isAutoMinBitrate(minKbps)) min(AUTO_FLOOR_KBPS, low) else low,
        extraKbps = AUDIO_WIRE_KBPS,
        thinExtraKbps = THIN_AUDIO_WIRE_KBPS,
    )
}

/**
 * На какой битрейт настраивать кодер: с него пойдёт и первый ключевой кадр, раньше любого решения автобитрейта. Поэтому это не
 * потолок, а то, с чего автобитрейт начинает. Без него — ровно заданное.
 */
public val StreamSettings.startBitrateKbps: Int
    get() = if (!abrEnabled || twitchDirectEnabled) videoBitrateKbps else abrConfig(minVideoBitrateKbps, videoBitrateKbps, latencyMs).startKbps

/** Кадр почти замирает, но видно, что эфир жив, а в сети на 400 кбит/с остаётся место звуку. */
private const val AUTO_FLOOR_KBPS = 150

/** Звук 128 кбит/с уходит короткими пакетами, с заголовками TS и SRT его в полтора раза больше. */
private const val AUDIO_WIRE_KBPS = 200

/** Тонкий звук: один пакет TS на кадр и те же заголовки. */
private const val THIN_AUDIO_WIRE_KBPS = 80
