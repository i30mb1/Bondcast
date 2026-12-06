package n7.bondcast.logging

import platform.Foundation.NSLog

internal actual fun platformLog(level: Log.Level, tag: String, message: String, error: Throwable?) {
    val text = if (error == null) message else message + "\n" + error.stackTraceToString()
    // через %@, а не строкой формата: в сообщении бывают проценты
    NSLog("%@", "${level.letter}/$tag: $text")
}
