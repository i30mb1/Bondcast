package n7.bondcast.logging

import platform.Foundation.NSLog

internal actual fun platformLog(level: Log.Level, tag: String, message: String, error: Throwable?) {
    val text = if (error == null) message else message + "\n" + error.stackTraceToString()
    NSLog(nsLogFormat("${level.letter}/$tag: $text"))
}

/**
 * Текст — сама строка формата, без `%@` с аргументом: строку Kotlin в вариадик NSLog не превращает
 * в NSString, и приложение падало на первой же записи. Проценты удваиваем, иначе NSLog примет их за формат.
 */
internal fun nsLogFormat(text: String): String = text.replace("%", "%%")
