package n7.bondcast.logging

import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/** Лог текущего запуска. */
public const val CURRENT_LOG_NAME: String = "session.log"

/** Лог прошлого запуска — то, что нужно после падения, когда текущий уже пустой. */
public const val PREVIOUS_LOG_NAME: String = "session.1.log"

/**
 * Пишет строки в файл с ротацией на два поколения.
 *
 * Двух хватает и по делу, и по размеру письма: текущий сеанс плюс предыдущий. Больше — это
 * уже мегабайты вложения, которые почтовик может и не пропустить.
 *
 * Класс намеренно ничего не знает про платформу (файлы — через kotlinx-io) — так его поведение
 * проверяется обычным тестом, а не на устройстве, и он один и тот же на Android и iOS.
 */
public class SessionLogWriter(
    private val dir: Path,
    private val maxFileBytes: Long,
) {

    private val current = Path(dir, CURRENT_LOG_NAME)
    private val previous = Path(dir, PREVIOUS_LOG_NAME)
    private var out: Sink? = null

    init {
        SystemFileSystem.createDirectories(dir)
        // лог прошлого запуска сдвигаем, а не дописываем: после падения важно видеть,
        // где именно оборвался предыдущий сеанс, не смешивая его с новым
        if (current.size() > 0) rotate()
    }

    public fun append(line: String) {
        val stream = out ?: openStream()
        runCatching {
            stream.writeString(line)
            stream.writeString("\n")
            // сбрасываем сразу: если приложение упадёт, самое интересное — последние строки
            stream.flush()
        }
        if (current.size() >= maxFileBytes) rotate()
    }

    /** Прошлый запуск первым, текущий последним — читать письмо надо по порядку. */
    public fun files(): List<Path> = listOf(previous, current).filter { it.size() > 0 }

    public fun close() {
        closeStream()
    }

    private fun openStream(): Sink =
        SystemFileSystem.sink(current, append = true).buffered().also { out = it }

    private fun rotate() {
        closeStream()
        runCatching { SystemFileSystem.delete(previous, mustExist = false) }
        runCatching { SystemFileSystem.atomicMove(current, previous) }
    }

    private fun closeStream() {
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

/**
 * Склеивает прошлый и текущий запуск в один файл [out] с шапкой [header], вырезая [secrets].
 * Общая часть [SessionLog.dump] для обеих платформ.
 */
internal fun dumpLogs(files: List<Path>, out: Path, header: String, secrets: List<String>): Path? {
    if (files.isEmpty()) return null
    val body = files.joinToString("\n") { it.readText() }
    val raw = if (header.isBlank()) body else header.trimEnd() + "\n\n" + body
    return runCatching {
        out.parent?.let(SystemFileSystem::createDirectories)
        out.writeText(redactLog(raw, secrets))
        out
    }.getOrNull()
}
