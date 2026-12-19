package n7.bondcast.logging

import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readLine
import kotlinx.io.writeString
import kotlin.math.max
import kotlin.math.min

/** Больше почтовик может и не пропустить. */
internal const val MAIL_LOG_BYTES = 8L * 1024L * 1024L

/**
 * Прошлый и текущий запуск одним файлом [out]: шапка [header], дальше строки без [secrets].
 * От запуска, который не влезает, остаются начало и конец. Переписываем построчно, а не целиком в
 * памяти: на диске десятки мегабайт. Общая часть [SessionLog.dump] для обеих платформ.
 */
internal fun dumpLogs(
    dir: Path,
    out: Path,
    header: String,
    secrets: List<String>,
    maxBytes: Long = MAIL_LOG_BYTES,
): Path? {
    val runs = logRuns(dir).takeLast(2)
    if (runs.isEmpty()) return null
    return runCatching {
        out.parent?.let(SystemFileSystem::createDirectories)
        SystemFileSystem.sink(out).buffered().use { sink ->
            if (header.isNotBlank()) sink.writeString(redactLog(header.trimEnd(), secrets) + "\n")
            for (run in runs) {
                // короткий запуск отдаёт свою половину длинному
                val others = runs.sumOf { it.size } - run.size
                sink.writeString(if (run === runs.last()) "\n===== этот запуск =====\n" else "\n===== прошлый запуск =====\n")
                copyRun(run, budget = max(maxBytes / runs.size, maxBytes - others), secrets, sink)
            }
        }
        out
    }.getOrNull()
}

private fun copyRun(run: LogRun, budget: Long, secrets: List<String>, sink: Sink) {
    val size = run.size
    val fits = size <= budget
    val headEnd = if (fits) size else min(budget / 4, run.parts.first().size)
    val tailStart = if (fits) size else size - (budget - headEnd)

    var partStart = 0L
    var copiedTo = 0L
    var nextIndex = 0
    var evicted = false
    for (part in run.parts) {
        evicted = evicted || part.index != nextIndex
        nextIndex = part.index + 1
        val partEnd = partStart + part.size
        for ((from, to) in listOf(partStart to min(partEnd, headEnd), max(partStart, tailStart) to partEnd)) {
            if (from >= to) continue
            if (from > copiedTo || evicted) {
                val onDisk = if (from > copiedTo) " ${(from - copiedTo) / 1024} КБ" else ""
                sink.writeString("===== пропущено$onDisk${if (evicted) ", часть записей уже вытеснена новыми" else ""} =====\n")
                evicted = false
            }
            // кусок могло вытеснить прямо сейчас: лог продолжает писаться
            runCatching { copyLines(part.path, from - partStart, to - partStart, secrets, sink) }
            copiedTo = to
        }
        partStart = partEnd
    }
}

private fun copyLines(file: Path, from: Long, to: Long, secrets: List<String>, sink: Sink) {
    SystemFileSystem.source(file).buffered().use { source ->
        source.skip(from)
        var position = from
        // попали в середину строки — её остаток без начала только путает
        if (from > 0) position += (source.readLine() ?: return).bytes()
        while (position < to) {
            val line = source.readLine() ?: return
            position += line.bytes()
            sink.writeString(redactLog(line, secrets))
            sink.writeString("\n")
        }
    }
}

/** Сколько строка занимает в файле вместе с переводом строки. */
private fun String.bytes() = encodeToByteArray().size + 1L
