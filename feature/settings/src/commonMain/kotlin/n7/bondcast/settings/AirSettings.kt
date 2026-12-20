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

/**
 * С какими настройками показывать чат. У новичка в окне «Чат» есть только вход, канал и размер: выключенные «Экспертом» ники
 * вернуть ему было бы негде. Сохранённое, как и в [forAir], не меняется.
 */
public fun StreamSettings.forChat(): StreamSettings = if (expertMode) this else copy(
    chatShowNicknames = Auto.chatShowNicknames,
    chatShowBadges = Auto.chatShowBadges,
    chatHideCommands = Auto.chatHideCommands,
    chatOpacityPercent = Auto.chatOpacityPercent,
    chatMessageLimit = Auto.chatMessageLimit,
    chatFadeTopEnabled = Auto.chatFadeTopEnabled,
    chatAutoEraseEnabled = Auto.chatAutoEraseEnabled,
)

private val Auto = StreamSettings()
