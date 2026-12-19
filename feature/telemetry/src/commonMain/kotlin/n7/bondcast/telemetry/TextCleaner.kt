package n7.bondcast.telemetry

import n7.bondcast.logging.REDACTED
import n7.bondcast.logging.redactLog
import n7.bondcast.settings.StreamSettings

/**
 * Убирает из текста ошибки всё, чего в файле быть не должно: пароли и ключи, адреса, имя потока.
 * [redactLog] адреса намеренно оставляет — письмо автору человек отправляет сам, а эти данные
 * уходят без него.
 */
internal class TextCleaner(settings: StreamSettings) {

    private val secrets = with(settings) { listOf(passphrase, twitchStreamKey, obsPassword, telemetryPassword) }

    // имена бывают и в одну букву — вырезаем только целым словом
    private val names = with(settings) { listOf(streamName, host, srtlaHost, obsHost) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .map { Regex("(?<!\\w)${Regex.escape(it)}(?!\\w)", RegexOption.IGNORE_CASE) }

    fun clean(text: String): String {
        var result = redactLog(text, secrets)
        for (pattern in names + ADDRESSES) result = result.replace(pattern, REDACTED)
        return result.take(MAX_TEXT)
    }

    private companion object {
        const val MAX_TEXT = 200

        val ADDRESSES = listOf(
            Regex("""[A-Za-z][A-Za-z0-9+.\-]*://\S+"""),
            Regex("""\d{1,3}(\.\d{1,3}){3}(:\d+)?"""),
            // IPv6; заодно пострадает время вида 12:30:45 — не жалко
            Regex("""[0-9A-Fa-f]{0,4}:[0-9A-Fa-f]{0,4}:[0-9A-Fa-f:.]*"""),
            // имена серверов. Классы вроде java.io.IOException остаются: они кончаются с заглавной
            Regex("""(?<![\w.\-])[a-z0-9\-]+(\.[a-z0-9\-]+)*\.[a-z]{2,}(:\d+)?(?!\w|\.\w)"""),
        )
    }
}
