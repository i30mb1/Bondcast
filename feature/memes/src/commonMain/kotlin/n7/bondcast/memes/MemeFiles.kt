package n7.bondcast.memes

import okio.BufferedSink
import okio.FileHandle
import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

/**
 * Файлы мемов на телефоне: `<sha256>` — целый, `<sha256>.part` — недокачанный, `memes.json` — применённый список.
 *
 * @param freeBytes сколько места осталось в телефоне.
 */
internal class MemeFiles(private val disk: FileSystem, private val dir: Path, private val freeBytes: () -> Long) {

    fun load(): MemeList? {
        disk.createDirectories(dir)
        return runCatching { MemeListJson.read(disk.read(dir / LIST) { readUtf8() }) }.getOrNull()
    }

    fun save(list: MemeList) {
        val draft = dir / "$LIST$PART"
        disk.write(draft) { writeUtf8(MemeListJson.write(list)) }
        disk.atomicMove(draft, dir / LIST)
    }

    /** Имя целый файл получает только после проверки, поэтому дальше хватает размера. */
    fun has(file: MemeFile): Boolean = sizeOf(whole(file)) == file.size

    fun hasAll(meme: Meme): Boolean = meme.files.all(::has)

    fun read(file: MemeFile): ByteArray = disk.read(whole(file)) { readByteArray() }

    fun open(file: MemeFile): FileHandle = disk.openReadOnly(whole(file))

    fun partSize(file: MemeFile): Long = sizeOf(part(file)) ?: 0

    fun append(file: MemeFile): BufferedSink = disk.appendingSink(part(file)).buffer()

    fun dropPart(file: MemeFile) = disk.delete(part(file))

    /** Докачанный файл — тот самый: переименовать. Нет — выбросить. */
    fun finish(file: MemeFile): Boolean {
        val same = HashingSource.sha256(disk.source(part(file))).use { source ->
            source.buffer().readAll(blackholeSink())
            source.hash.hex() == file.sha256
        }
        if (same) disk.atomicMove(part(file), whole(file)) else dropPart(file)
        return same
    }

    /** Удалить всё, чего нет в [list]. */
    fun clean(list: MemeList) {
        val keep = list.files.mapTo(HashSet()) { it.sha256 } + LIST
        disk.list(dir).filter { it.name !in keep }.forEach { path -> runCatching { disk.delete(path) } }
    }

    fun free(): Long = freeBytes()

    private fun whole(file: MemeFile): Path = dir / file.sha256

    private fun part(file: MemeFile): Path = dir / (file.sha256 + PART)

    private fun sizeOf(path: Path): Long? = disk.metadataOrNull(path)?.takeIf { it.isRegularFile }?.size

    private companion object {
        const val LIST = "memes.json"
        const val PART = ".part"
    }
}
