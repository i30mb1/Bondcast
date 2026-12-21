package n7.bondcast.settings

/**
 * С какими настройками эфир пойдёт на самом деле.
 *
 * У новичка разрешение, кадры, битрейт и задержку решает приложение: на его экране этих чисел нет, и оставшееся от «Эксперта»
 * портило бы картинку без видимой причины. Сохранённое при этом не меняется и возвращается вместе с «Экспертом».
 *
 * Нетронутый битрейт «Эксперта» — тоже дело приложения: 4500 стоит там само собой, и считать его пределом, который задал
 * человек, нельзя. Иначе тот, кто включил «Эксперта» ради цифр связи, терял бы в качестве, ничего не выбрав.
 *
 * Пароль SRT и адреса действуют всегда: это не вкус, а условия, на которых сервер пускает.
 */
public fun StreamSettings.forAir(): StreamSettings {
    val air = if (expertMode) this else copy(
        width = Auto.width,
        height = Auto.height,
        fps = Auto.fps,
        videoBitrateKbps = Auto.videoBitrateKbps,
        bitrateChosen = Auto.bitrateChosen,
        abrEnabled = Auto.abrEnabled,
        minVideoBitrateKbps = Auto.minVideoBitrateKbps,
        latencyMs = Auto.latencyMs,
    )
    // прямой Twitch и эфир без автобитрейта под сеть не подстраиваются: там это не потолок, а сам битрейт
    val adapts = air.abrEnabled && !air.twitchDirectEnabled
    return if (adapts && !air.hasOwnBitrate) air.copy(videoBitrateKbps = autoTopKbps) else air
}

/** Битрейт задал человек, и это твёрдый предел. Спрашивать у сохранённого, а не у [forAir]: там уже число автоматики. */
public val StreamSettings.hasOwnBitrate: Boolean
    get() = bitrateChosen || videoBitrateKbps != Auto.videoBitrateKbps

/** Предел, выше которого нельзя даже ради качества, кбит/с. null — человек его не задавал. */
public val StreamSettings.hardLimitKbps: Int?
    get() = videoBitrateKbps.takeIf { expertMode && hasOwnBitrate }

/**
 * Размер кадра решает приложение: у новичка всегда, у «Эксперта» — пока он разрешение не менял. Тогда на слабой сети кадр
 * меньше (лестница разрешений), а сервер доводит его до прежнего. Своё разрешение «Эксперта» — его выбор, его не трогаем.
 * Спрашивать у [forAir]: у новичка там уже разрешение автоматики.
 */
public val StreamSettings.resolutionByApp: Boolean
    get() = width == Auto.width && height == Auto.height

/** У «Эксперта» свои числа картинки или задержки, и новичку о них стоит напомнить. */
public val StreamSettings.hasExpertNumbers: Boolean
    get() = hasOwnBitrate || width != Auto.width || height != Auto.height || fps != Auto.fps || abrEnabled != Auto.abrEnabled ||
        minVideoBitrateKbps != Auto.minVideoBitrateKbps || latencyMs != Auto.latencyMs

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
