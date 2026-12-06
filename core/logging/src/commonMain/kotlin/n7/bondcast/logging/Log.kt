package n7.bondcast.logging

import kotlin.concurrent.atomics.AtomicReference

/**
 * Журнал для общего кода — те же вызовы, что у `android.util.Log`, чтобы перенос кода в commonMain
 * сводился к смене импорта.
 *
 * На Android строки уходят в logcat (а лог сеанса снимает их оттуда), на iOS — в консоль
 * и, пока лог сеанса запущен, в его файл через [tap].
 */
public object Log {

    public enum class Level(public val letter: Char) { Debug('D'), Info('I'), Warn('W'), Error('E') }

    /** Куда ещё отдавать строки, кроме системного журнала. Ставит лог сеанса на iOS. */
    internal val tap: AtomicReference<((String) -> Unit)?> = AtomicReference(null)

    public fun d(tag: String, message: String): Unit = write(Level.Debug, tag, message, null)

    public fun i(tag: String, message: String): Unit = write(Level.Info, tag, message, null)

    public fun w(tag: String, message: String, error: Throwable? = null): Unit = write(Level.Warn, tag, message, error)

    public fun e(tag: String, message: String, error: Throwable? = null): Unit = write(Level.Error, tag, message, error)

    private fun write(level: Level, tag: String, message: String, error: Throwable?) {
        platformLog(level, tag, message, error)
        tap.load()?.let { sink ->
            val line = buildString {
                append(level.letter).append('/').append(tag).append(": ").append(message)
                if (error != null) append('\n').append(error.stackTraceToString())
            }
            runCatching { sink(line) }
        }
    }
}

internal expect fun platformLog(level: Log.Level, tag: String, message: String, error: Throwable?)
