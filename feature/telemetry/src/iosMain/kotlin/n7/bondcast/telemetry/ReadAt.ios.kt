package n7.bondcast.telemetry

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.io.IOException
import kotlinx.io.files.Path
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek

@OptIn(ExperimentalForeignApi::class)
internal actual fun Path.readAt(offset: Long, maxBytes: Int): ByteArray {
    if (maxBytes <= 0) return ByteArray(0)
    val file = fopen(toString(), "rb") ?: throw IOException("файл не открылся: $name")
    try {
        if (fseek(file, offset, SEEK_SET) != 0) throw IOException("нет такого места: $offset")
        val bytes = ByteArray(maxBytes)
        val count = bytes.usePinned { fread(it.addressOf(0), 1.convert(), maxBytes.convert(), file) }
        return bytes.copyOf(count.toInt())
    } finally {
        fclose(file)
    }
}
