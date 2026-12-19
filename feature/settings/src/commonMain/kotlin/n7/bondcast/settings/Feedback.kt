package n7.bondcast.settings

/** Куда уходят пожелания. */
public const val FEEDBACK_EMAIL: String = "fate.i30mb1@gmail.com"

/**
 * Значения из настроек, которых в письме быть не должно.
 *
 * Адреса и порты сюда НЕ входят — без них разбирать проблемы с подключением бессмысленно.
 */
internal fun StreamSettings.secretsForLog(): List<String> =
    listOf(passphrase, twitchStreamKey, obsPassword, telemetryPassword)

/** Настройки эфира одной строкой — половина вопросов «а как у тебя настроено» отпадает сразу. */
internal fun StreamSettings.summaryForMail(): String = buildString {
    appendLine("видео: ${width}x$height@$fps, ${videoCodec.name}, $videoBitrateKbps кбит/с" + if (abrEnabled) ", ABR" else "")
    appendLine("задержка SRT: $latencyMs мс")
    val target = when {
        twitchDirectEnabled -> "Twitch напрямую"
        bondingEnabled -> "свой сервер, бондинг SRTLA"
        else -> "свой сервер, SRT"
    }
    append("куда: $target")
}
