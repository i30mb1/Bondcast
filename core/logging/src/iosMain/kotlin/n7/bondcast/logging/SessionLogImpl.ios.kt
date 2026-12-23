package n7.bondcast.logging

import kotlinx.io.files.Path
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

public fun sessionLog(header: String): SessionLog = SessionLogImpl(header)

/**
 * Лог сеанса на iOS. Своего logcat у приложения нет — пишем то, что прошло через [Log]:
 * общий код и iOS-часть журналируют только через него.
 */
private class SessionLogImpl(private val header: String) : SessionLog {

    private var writer: SessionLogWriter? = null

    // журналируют из любых потоков, а писатель однопоточный — на Android его кормит один читатель logcat
    private val lock = NSLock()

    // logcat ставит время сам, а здесь некому: без него строку не сопоставить ни с записью эфира, ни с журналом сервера
    private val clock = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        dateFormat = "MM-dd HH:mm:ss.SSS"
    }

    override fun start() {
        if (writer != null) return
        val target = SessionLogWriter(Path(cacheDir(), LOG_DIR_NAME))
        writer = target
        header.lines().forEach(target::append)
        Log.tap.store { line ->
            lock.lock()
            try {
                target.append("${clock.stringFromDate(NSDate())} $line")
            } finally {
                lock.unlock()
            }
        }
    }

    override fun stop() {
        Log.tap.store(null)
        runCatching { writer?.close() }
        writer = null
    }

    override fun dump(header: String, secrets: List<String>): Path? = dumpLogs(
        dir = Path(cacheDir(), LOG_DIR_NAME),
        out = Path(cacheDir(), SHARE_DIR_NAME, SHARE_FILE_NAME),
        header = header,
        secrets = secrets,
    )

    private fun cacheDir(): String =
        NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
}
