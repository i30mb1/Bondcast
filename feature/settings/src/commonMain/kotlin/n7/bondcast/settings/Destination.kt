package n7.bondcast.settings

/** Чего не хватает, чтобы эфиру было куда идти. */
public enum class MissingDestination { SERVER, TWITCH_KEY }

/** null — всё на месте. Выходить в эфир без этого незачем: подключаться он будет вечно. */
public val StreamSettings.missingDestination: MissingDestination?
    get() = when {
        twitchDirectEnabled -> MissingDestination.TWITCH_KEY.takeIf { twitchStreamKey.isBlank() }
        telemetryAddress == null -> MissingDestination.SERVER
        else -> null
    }

/**
 * Бондинг и пульт OBS живут рядом со своим сервером, с Twitch напрямую им работать не с чем. Сохранённое при этом не трогаем:
 * вернулся на свой сервер — всё как было.
 */
public val StreamSettings.usesBonding: Boolean get() = bondingEnabled && !twitchDirectEnabled

public val StreamSettings.usesObs: Boolean get() = obsEnabled && !twitchDirectEnabled && obsHost.isNotBlank()
