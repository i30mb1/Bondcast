package n7.bondcast.logging

import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * Пишет лог запуска кусками и следит, чтобы он не разросся, — см. [LogLimits].
 *
 * Класс намеренно ничего не знает про платформу (файлы — через kotlinx-io) — так его поведение
 * проверяется обычным тестом, а не на устройстве, и он один и тот же на Android и iOS.
 */
public class SessionLogWriter(
    private val dir: Path,
    private val limits: LogLimits = LogLimits(),
) {

    // новый запуск — новые файлы: после падения важно видеть, где именно оборвался прошлый
    private val run: Int
    private var part = 0
    private var partBytes = 0L
    private var out: Sink? = null

    init {
        runCatching {
            SystemFileSystem.createDirectories(dir)
            adoptOldLogs(dir)
        }
        run = (logRuns(dir).lastOrNull()?.number ?: 0) + 1
        pruneLogs(dir, limits, run)
    }

    public fun append(line: String) {
        val bytes = (line + "\n").encodeToByteArray()
        runCatching {
            val stream = out ?: SystemFileSystem.sink(logPartPath(dir, run, part), append = true).buffered().also { out = it }
            stream.write(bytes)
            // сбрасываем сразу: если приложение упадёт, самое интересное — последние строки
            stream.flush()
            partBytes += bytes.size
        }.onFailure { close() }
        if (partBytes >= if (part == 0) limits.headBytes else limits.partBytes) {
            close()
            part++
            partBytes = 0L
            pruneLogs(dir, limits, run)
        }
    }

    public fun close() {
        runCatching { out?.close() }
        out = null
    }
}

/** Размер файла; несуществующий — ноль. */
internal fun Path.size(): Long = SystemFileSystem.metadataOrNull(this)?.size ?: 0L

/** Текст файла целиком; нечитаемый — пустая строка. */
public fun Path.readText(): String =
    runCatching { SystemFileSystem.source(this).buffered().use { it.readString() } }.getOrDefault("")

/** Перезаписывает файл текстом. */
public fun Path.writeText(text: String) {
    SystemFileSystem.sink(this).buffered().use { it.writeString(text) }
}
