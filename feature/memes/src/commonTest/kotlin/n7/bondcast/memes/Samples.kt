package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import n7.bondcast.overlay.OverlayPicture
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import kotlin.random.Random

internal fun meme(reward: String, durationMs: Long = 1_000, sound: MemeFile? = MemeFile("a".repeat(64), 1), frames: MemeFile? = null) =
    Meme(reward, "Мем $reward", durationMs, 0f, sound, frames)

internal fun ByteArray.asMemeFile() = MemeFile(toByteString().sha256().hex(), size.toLong())

/** Настоящий диск: переименование и дозапись проверяются на нём, а не на модели. */
internal fun tempDir(): Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "memes-${Random.nextLong().toULong()}"

/** Отдельная от теста область на его виртуальных часах: закрыть в конце, иначе тест ждал бы её вечно. */
internal fun TestScope.ownScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

internal fun wav(frames: Int, rate: Int = 48_000, channels: Int = 1, bits: Int = 16, format: Int = 1, extra: Boolean = false, dataSize: Int? = null): ByteArray =
    wav(ByteArray(frames * 2) { it.toByte() }, rate, channels, bits, format, extra, dataSize)

/** @param data отсчёты как в файле. */
internal fun wav(data: ByteArray, rate: Int = 48_000, channels: Int = 1, bits: Int = 16, format: Int = 1, extra: Boolean = false, dataSize: Int? = null): ByteArray {
    val body = Buffer().writeUtf8("WAVEfmt ").writeIntLe(16).writeShortLe(format).writeShortLe(channels)
        .writeIntLe(rate).writeIntLe(rate * channels * bits / 8).writeShortLe(channels * bits / 8).writeShortLe(bits)
    // нечётный кусок дополняется байтом, которого нет в его длине
    if (extra) body.writeUtf8("LIST").writeIntLe(3).writeUtf8("abc").writeByte(0)
    body.writeUtf8("data").writeIntLe(dataSize ?: data.size).write(data)
    return Buffer().writeUtf8("RIFF").writeIntLe(body.size.toInt()).write(body.readByteArray()).readByteArray()
}

/** @param steps конец шага и номер кадра. */
internal class Pack(
    val steps: List<Pair<Int, Int>> = listOf(100 to 0, 200 to 1, 300 to 2),
    val frames: List<ByteArray> = listOf("k0", "k1", "k2").map { it.encodeToByteArray() },
    val width: Int = 320,
    val height: Int = 180,
    val magic: String = "BCFP",
    val version: Int = 1,
    val stepCount: Int = steps.size,
    val frameCount: Int = frames.size,
    val shift: Int = 0,
    val tail: Int = 0,
) {
    fun bytes(): ByteArray {
        val out = Buffer().writeUtf8(magic).writeByte(version).writeByte(0).writeShort(width).writeShort(height)
            .writeInt(stepCount).writeInt(frameCount)
        steps.forEach { (end, frame) -> out.writeInt(end).writeInt(frame) }
        var at = 18 + (steps.size + frames.size) * 8 + shift
        frames.forEach {
            out.writeInt(at).writeInt(it.size)
            at += it.size
        }
        frames.forEach { out.write(it) }
        return out.readByteArray().let { if (tail < 0) it.copyOf(it.size + tail) else it }
    }
}

internal class FakePicture(override val width: Int, override val height: Int) : OverlayPicture {
    var content = ""
}

internal class FakeDecoder : PictureDecoder {
    val decoded = ArrayList<String>()
    var blanks = 0

    override fun blank(width: Int, height: Int): OverlayPicture = FakePicture(width, height).also { blanks++ }

    override fun decode(bytes: ByteArray, length: Int, into: OverlayPicture): Boolean {
        val text = bytes.decodeToString(0, length)
        if (text.startsWith("x")) return false
        decoded += text
        (into as FakePicture).content = text
        return true
    }
}
