package n7.bondcast.telemetry

import kotlinx.io.files.Path
import java.io.RandomAccessFile

internal actual fun Path.readAt(offset: Long, maxBytes: Int): ByteArray = RandomAccessFile(toString(), "r").use { file ->
    val bytes = ByteArray(minOf(maxBytes.toLong(), (file.length() - offset).coerceAtLeast(0)).toInt())
    file.seek(offset)
    file.readFully(bytes)
    bytes
}
