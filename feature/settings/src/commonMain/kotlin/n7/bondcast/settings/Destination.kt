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

public val StreamSettings.usesObs: Boolean get() = usesObsServer || usesObsDirectly

/**
 * Пульт через свой сервер: адрес и пароль уже есть в коде панели, а с OBS говорит она сама. Настраивать нечего, поэтому включён
 * всегда. Уступает прямому подключению, если «Вручную» включили именно его или у OBS свой адрес: стоит на другом компьютере, и
 * панель до него не дотянется.
 */
public val StreamSettings.usesObsServer: Boolean
    get() = telemetryPassword.isNotBlank() && telemetryAddress != null && !(usesObsDirectlySet && (expertMode || serverAddresses().obsHost.isNotBlank()))

/** Пульт напрямую, по WebSocket: OBS отдельно от сервера или сервер чужой. */
public val StreamSettings.usesObsDirectly: Boolean get() = usesObsDirectlySet && !usesObsServer

private val StreamSettings.usesObsDirectlySet: Boolean get() = obsEnabled && !twitchDirectEnabled && obsHost.isNotBlank()
