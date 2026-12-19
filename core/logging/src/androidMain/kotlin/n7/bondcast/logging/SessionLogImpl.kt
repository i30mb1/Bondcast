package n7.bondcast.logging

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.io.files.Path

private const val TAG = "SessionLog"

public fun sessionLog(context: Context): SessionLog = SessionLogImpl(context.applicationContext)

internal class SessionLogImpl(private val context: Context) : SessionLog {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var writer: SessionLogWriter? = null
    private var process: Process? = null
    private var job: Job? = null

    override fun start() {
        if (job != null) return
        val target = SessionLogWriter(Path(context.cacheDir.path, LOG_DIR_NAME))
        writer = target
        deviceSummary(context).lines().forEach(target::append)
        job = scope.launch {
            runCatching {
                // --pid своего процесса: чужие логи приложению всё равно не отдадут начиная
                // с Android 4.1, а так в файл не попадает шум всей системы
                // PipelineWatcher — по строке на каждый кадр кодера, больше половины журнала эфира
                val started = ProcessBuilder("logcat", "-v", "time", "--pid=${android.os.Process.myPid()}", "PipelineWatcher:S", "*:V")
                    .redirectErrorStream(true)
                    .start()
                process = started
                started.inputStream.bufferedReader().forEachLine(target::append)
            }.onFailure { Log.w(TAG, "читатель logcat остановлен: $it") }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        // именно destroy закрывает stdin читателя — без этого корутина висит на readLine
        runCatching { process?.destroy() }
        process = null
        runCatching { writer?.close() }
    }

    override fun dump(header: String, secrets: List<String>): Path? = dumpLogs(
        dir = Path(context.cacheDir.path, LOG_DIR_NAME),
        out = Path(context.cacheDir.path, SHARE_DIR_NAME, SHARE_FILE_NAME),
        header = header,
        secrets = secrets,
    )
}
