package n7.bondcast.faces

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSProcessInfo
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy
import platform.zlib.Z_OK
import platform.zlib.uLongfVar
import platform.zlib.uncompress

/** У тестов своего приложения нет: им папку с файлами называет Gradle. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun appFile(name: String): ByteArray {
    val folder = NSProcessInfo.processInfo.environment["FACES_FILES"] as? String
    val path = folder?.let { "$it/$name" } ?: NSBundle.mainBundle.pathForResource(name, ofType = null)
    val data = checkNotNull(path?.let { NSData.dataWithContentsOfFile(it) }) { "нет файла $name" }
    return ByteArray(data.length.toInt()).also { bytes -> bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) } }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun inflate(packed: ByteArray, from: Int, size: Int, into: ByteArray, count: Int) = memScoped {
    val done = alloc<uLongfVar>().apply { value = count.convert() }
    val result = packed.usePinned { source ->
        into.usePinned { uncompress(it.addressOf(0).reinterpret(), done.ptr, source.addressOf(from).reinterpret(), size.convert()) }
    }
    check(result == Z_OK && done.value.toInt() == count) { "разжалось ${done.value} из $count: $result" }
}
