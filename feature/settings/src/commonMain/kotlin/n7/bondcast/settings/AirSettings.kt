package n7.bondcast.settings

/**
 * С какими настройками эфир пойдёт на самом деле.
 *
 * У новичка разрешение, кадры, битрейт и задержку решает приложение: на его экране этих чисел нет, и оставшееся от «Эксперта»
 * портило бы картинку без видимой причины. Сохранённое при этом не меняется и возвращается вместе с «Экспертом».
 *
 * Пароль SRT и адреса действуют всегда: это не вкус, а условия, на которых сервер пускает.
 */
public fun StreamSettings.forAir(): StreamSettings = if (expertMode) this else copy(
    width = Auto.width,
    height = Auto.height,
    fps = Auto.fps,
    videoBitrateKbps = Auto.videoBitrateKbps,
    abrEnabled = Auto.abrEnabled,
    minVideoBitrateKbps = Auto.minVideoBitrateKbps,
    latencyMs = Auto.latencyMs,
)

private val Auto = StreamSettings()
