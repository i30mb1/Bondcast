package n7.bondcast.logging

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Сколько лога храним.
 *
 * Длинный эфир пишет десятки мегабайт, а нужны от него начало (настройки, подключение) и конец, где
 * сломалось. Поэтому запуск лежит кусками: первый не трогаем, дальше вытесняются самые старые.
 */
public data class LogLimits(
    val runs: Int = 5,
    /** Начало запуска — сохраняется всегда. */
    val headBytes: Long = MB,
    val partBytes: Long = 2 * MB,
    val runBytes: Long = 20 * MB,
    val totalBytes: Long = 60 * MB,
)

private const val MB = 1024L * 1024L

/** Имена файлов до версии с кусками: текущий и прошлый запуск. */
internal const val OLD_CURRENT_NAME = "session.log"
internal const val OLD_PREVIOUS_NAME = "session.1.log"

private val PART_NAME = Regex("""run-(\d+)-(\d+)\.log""")

internal class LogPart(val run: Int, val index: Int, val path: Path, val size: Long)

/** Один запуск приложения: куски по порядку. Дырка в номерах — вытесненная середина. */
internal class LogRun(val number: Int, val parts: List<LogPart>) {
    val size: Long get() = parts.sumOf { it.size }
}

internal fun logPartPath(dir: Path, run: Int, part: Int) = Path(dir, "run-$run-$part.log")

/** Запуски в каталоге, старые первыми. */
internal fun logRuns(dir: Path): List<LogRun> {
    val files = runCatching { SystemFileSystem.list(dir) }.getOrDefault(emptyList())
    return files
        .mapNotNull { file ->
            val (run, part) = PART_NAME.matchEntire(file.name)?.destructured ?: return@mapNotNull null
            LogPart(run.toIntOrNull() ?: return@mapNotNull null, part.toIntOrNull() ?: return@mapNotNull null, file, file.size())
        }
        .groupBy { it.run }
        .map { (run, parts) -> LogRun(run, parts.sortedBy { it.index }) }
        .sortedBy { it.number }
}

/** Лог, написанный прежней версией, становится прошлым запуском: после обновления он ещё может понадобиться. */
internal fun adoptOldLogs(dir: Path) {
    val old = listOf(OLD_PREVIOUS_NAME, OLD_CURRENT_NAME).map { Path(dir, it) }.filter { it.size() > 0 }
    if (old.isEmpty()) return
    val run = (logRuns(dir).lastOrNull()?.number ?: 0) + 1
    old.forEachIndexed { part, file -> runCatching { SystemFileSystem.atomicMove(file, logPartPath(dir, run, part)) } }
}

/**
 * Освобождает место под следующий кусок.
 *
 * @param current запуск, который пишется: его начало не удаляем ни при каких условиях.
 */
internal fun pruneLogs(dir: Path, limits: LogLimits, current: Int) {
    val runs = logRuns(dir).map { it.number to it.parts.toMutableList() }.toMutableList()
    fun drop(parts: MutableList<LogPart>, index: Int) {
        runCatching { SystemFileSystem.delete(parts.removeAt(index).path, mustExist = false) }
    }

    // текущий запуск — один из runs, даже если ещё ничего не написал
    while (runs.count { it.first != current } > limits.runs - 1) {
        val (_, parts) = runs.removeAt(0)
        while (parts.isNotEmpty()) drop(parts, 0)
    }
    runs.firstOrNull { it.first == current }?.let { (_, parts) ->
        while (parts.size > 1 && parts.sumOf { it.size } + limits.partBytes > limits.runBytes) drop(parts, 1)
    }
    while (runs.sumOf { run -> run.second.sumOf { it.size } } + limits.partBytes > limits.totalBytes) {
        // сначала середины старых запусков, и только потом их начала
        val middle = runs.firstOrNull { it.second.size > 1 }
        val head = runs.firstOrNull { it.first != current && it.second.isNotEmpty() }
        when {
            middle != null -> drop(middle.second, 1)
            head != null -> drop(head.second, 0)
            else -> return
        }
    }
}
