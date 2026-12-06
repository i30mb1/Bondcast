package n7.bondcast.logging

internal actual fun platformLog(level: Log.Level, tag: String, message: String, error: Throwable?) {
    when (level) {
        Log.Level.Debug -> android.util.Log.d(tag, message, error)
        Log.Level.Info -> android.util.Log.i(tag, message, error)
        Log.Level.Warn -> android.util.Log.w(tag, message, error)
        Log.Level.Error -> android.util.Log.e(tag, message, error)
    }
}
