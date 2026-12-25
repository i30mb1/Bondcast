package n7.bondcast.faces

import java.util.zip.Inflater

/** Из ресурсов Java, а не assets: Context не нужен, и тесты на компьютере читают тот же файл. */
internal actual fun appFile(name: String): ByteArray =
    checkNotNull(ReadyPicture::class.java.getResourceAsStream("/faces/$name")) { "нет файла $name" }.use { it.readBytes() }

internal actual fun inflate(packed: ByteArray, from: Int, size: Int, into: ByteArray, count: Int) {
    val inflater = Inflater()
    try {
        inflater.setInput(packed, from, size)
        val done = inflater.inflate(into, 0, count)
        check(done == count) { "разжалось $done из $count" }
    } finally {
        inflater.end()
    }
}
