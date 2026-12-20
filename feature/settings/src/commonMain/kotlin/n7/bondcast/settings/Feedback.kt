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

/**
 * Настройки эфира одной строкой — половина вопросов «а как у тебя настроено» отпадает сразу. Числа — те, с которыми эфир
 * идёт на самом деле: у новичка сохранённые могли остаться от «Эксперта» и ничего не значат.
 */
internal fun StreamSettings.summaryForMail(): String = buildString {
    val air = forAir()
    appendLine("режим: " + if (expertMode) "эксперт" else "новичок, числа выбирает приложение")
    appendLine("видео: ${air.width}x${air.height}@${air.fps}, ${air.videoCodec.name}, ${air.videoBitrateKbps} кбит/с" + if (air.abrEnabled) ", ABR" else "")
    appendLine("задержка SRT: ${air.latencyMs} мс")
    val target = when {
        twitchDirectEnabled -> "Twitch напрямую"
        bondingEnabled -> "свой сервер, бондинг SRTLA"
        else -> "свой сервер, SRT"
    }
    append("куда: $target")
}
