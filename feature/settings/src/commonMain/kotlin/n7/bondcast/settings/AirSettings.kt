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
    videoBitrateKbps = if (twitchDirectEnabled) Auto.videoBitrateKbps else AUTO_TOP_KBPS,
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

/**
 * Потолок автоматики на свой сервер, кбит/с. Замер 20.12.2026, A024, HEVC 1080p24, тряская улица, оценка того, что видит зритель
 * после перекодирования в OBS (VMAF): прежний потолок 4500 — 72,9, этот — 78, а ещё выше — уже плюс два за каждые три мегабита.
 *
 * Прямой Twitch остаётся на прежнем: у него свой предел около 6000, а битрейт под сеть там не подстраивается.
 */
private const val AUTO_TOP_KBPS = 8_000
