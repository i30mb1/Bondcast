package n7.bondcast.memes

import okio.ByteString.Companion.decodeBase64
import okio.FileSystem
import okio.SYSTEM
import okio.use
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Файлы, которые сделала настоящая панель (memes-convert.js, ffmpeg 8.1): разбор сверен с сервером, а не с самим собой. */
class PanelFilesTest {

    private val dir = tempDir().also { FileSystem.SYSTEM.createDirectories(it) }

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    @Test
    fun `пачка кадров из панели читается`() {
        FileSystem.SYSTEM.write(dir / "pack") { write(PACK.decodeBase64()!!) }
        FileSystem.SYSTEM.openReadOnly(dir / "pack").use { file ->
            val pack = FramePack.parse(file)
            assertEquals(listOf(24, 16, 3, 400), listOf(pack.width, pack.height, pack.steps, pack.roundMs))
            assertEquals(listOf(0L, 200L, 300L, 400L), (0L..3L).map(pack::startOf))
            val buffer = ByteArray(pack.maxFrameBytes)
            val frames = (0L..2L).map { step -> buffer.copyOf(pack.read(file, step, buffer)) }
            for (frame in frames) {
                assertEquals("RIFF" to "WEBP", frame.decodeToString(0, 4) to frame.decodeToString(8, 12))
                // длина внутри WebP — без восьми байт её самой и слова RIFF
                assertEquals(frame.size - 8, frame[4].toUByte().toInt() + (frame[5].toUByte().toInt() shl 8))
            }
            // круг замкнулся: четвёртый шаг — снова первый кадр
            assertContentEquals(frames[0], buffer.copyOf(pack.read(file, 3, buffer)))
        }
    }

    @Test
    fun `звук из панели читается`() {
        val bytes = WAV.decodeBase64()!!.toByteArray()
        val sound = WavSound.parse(bytes)
        // 5 мс на 48 кГц, моно
        assertEquals(listOf(44, 480, 240), listOf(sound.offset, sound.length, sound.frames))
    }

    private companion object {
        const val PACK =
            "QkNGUAEAABgAEAAAAAMAAAADAAAAyAAAAAAAAAEsAAAAAQAAAZAAAAACAAAAQgAAAFIAAACUAAAAaAAAAPwAAABcUklGRkoAAABXRUJQVlA4ID4AAABQAwCd" +
            "ASoYABAAPnkwlEYkoyIhMAgAkA8JQBdl0A/AABCKAAD+8Gyv/4s5GI7PN//AnfgTvwJ3/gAsqoAAAFJJRkZgAAAAV0VCUFZQOCBUAAAAUAMAnQEqGAAQAD55" +
            "MJRGpKMiITAIAJAPCUATpdAPwAAQigAA/ug9IVf/52C1TeeyX/1OPycfk4/r2FaJPqGaIa3RsicudKvfiADI8hCMPsvOwAAAUklGRlQAAABXRUJQVlA4IEgA" +
            "AABQAwCdASoYABAAPnkwlEakoyIhMAgAkA8JQBYjUA/AABCKAAD+6Di//NgVzqjyF//U4/Jx+Tj+vYPfQPKzvX7JYAwAdmcAAAA="
        const val WAV =
            "UklGRgQCAABXQVZFZm10IBAAAAABAAEAgLsAAAB3AQACABAAZGF0YeABAAAAAAwO4hs4Kdg1k0EsTHVVRF2AYwVoyGqza8dqC2h+Y0ldc1UqTJFB3TU2KeEb" +
            "Eg4AAPXxH+TK1irKb77Ws42qvaKCnPyXOZVNlDmV9ZeCnLeijarWs2++I8rK1h/k7vEAAAsO4Rs2KdY1kUEqTHNVQ11+YwRox2qza8dqC2h+Y0ldc1UqTJFB" +
            "3TU2KeEbEg4AAPXxH+TK1irKb77Ws42qvaKCnPyXOZVNlDmV9ZeCnLeijarWs2++I8rK1h/k7vEAAAsO4Rs2KdY1kUEqTHNVQ11+YwRox2qza8dqC2h+Y0ld" +
            "c1UqTJFB3TU2KeEbEg4AAPXxH+TK1irKb77Ws42qvaKCnPyXOZVNlDmV9ZeCnLeijarWs2++I8rK1h/k7vEAAAsO4Rs2KdY1kUEqTHNVQ11+YwRox2qza8dq" +
            "C2h+Y0ldc1UqTJFB3TU2KeEbEg4AAPXxH+TK1irKb77Ws42qvaKCnPyXOZVNlDmV9ZeCnLeijarWs2++I8rK1h/k7vEAAAsO4Rs2KdY1kUEqTHNVQ11+YwRo" +
            "x2qza8dqC2h+Y0ldc1UqTJFB3TU2KeEbEg4AAPXxH+TK1irKb77Ws42qvaKCnPyXOZVNlDmV9ZeCnLaijarVs2++I8rJ1h/k7vE="
    }
}
