package n7.bondcast.telemetry

import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Файл эфира. Существует, пока не доехал до сервера целиком. */
internal class TelemetryFile(val id: String, val path: Path, var size: Long) {
    /** Докуда файл есть на сервере. После перезапуска приложения не помним: сервер скажет сам. */
    var sent: Long = 0
    var sentKnown: Boolean = false
}

/** Файлы эфиров на телефоне: один пишется, остальные ждут отправки. Зовут из одного потока. */
internal class TelemetryFiles(private val dir: Path, private val maxBytes: Long = 200L * 1024 * 1024) {

    private val files = ArrayList<TelemetryFile>()
    private var out: Sink? = null

    /** Прошлая запись оборвалась на полстроке: следующую начинаем с новой. */
    private var torn = false

    var current: TelemetryFile? = null
        private set

    /** Законченные, старые первыми. */
    val finished: List<TelemetryFile> get() = files.filter { it !== current }

    val pendingBytes: Long get() = files.sumOf { (it.size - it.sent).coerceAtLeast(0) }

    /** Подбирает файлы прошлых запусков, в том числе оборванные вместе с приложением. */
    fun load() {
        SystemFileSystem.createDirectories(dir)
        SystemFileSystem.list(dir)
            .filter { it.name.endsWith(EXTENSION) }
            .sortedBy { it.name }
            .mapTo(files) { TelemetryFile(it.name.removeSuffix(EXTENSION), it, sizeOf(it)) }
    }

    fun begin(id: String) {
        end()
        current = TelemetryFile(id, Path(dir, id + EXTENSION), 0).also { files += it }
    }

    fun append(line: String) {
        val file = current ?: return
        val bytes = ((if (torn) "\n" else "") + line + "\n").encodeToByteArray()
        while (files.sumOf { it.size } + bytes.size > maxBytes) {
            // доехавшие удаляются сразу, остались неотправленные: жертвуем самым старым, но не этим эфиром
            delete(finished.firstOrNull() ?: return)
        }
        try {
            val sink = out ?: SystemFileSystem.sink(file.path, append = true).buffered().also { out = it }
            sink.write(bytes)
            // сразу на диск: приложение могут убить в любой момент
            sink.flush()
            file.size += bytes.size
            torn = false
        } catch (e: Exception) {
            close()
            file.size = sizeOf(file.path)
            torn = file.size > 0
            throw e
        }
    }

    fun end() {
        close()
        current = null
        torn = false
    }

    fun delete(file: TelemetryFile) {
        files -= file
        SystemFileSystem.delete(file.path, mustExist = false)
    }

    /** Следующие целые строки для отправки, вместе до [limit] байт; null — таких нет. */
    fun chunk(file: TelemetryFile, limit: Int): ByteArray? {
        if (limit <= 0 || file.sent >= file.size) return null
        val bytes = file.path.readAt(file.sent, limit)
        val end = bytes.lastIndexOf('\n'.code.toByte()) + 1
        return if (end == 0) null else bytes.copyOf(end)
    }

    private fun close() {
        runCatching { out?.close() }
        out = null
    }

    private fun sizeOf(path: Path) = SystemFileSystem.metadataOrNull(path)?.size ?: 0L

    internal companion object {
        const val EXTENSION = ".jsonl"
    }
}
