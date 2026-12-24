package n7.bondcast.memes

import okio.FileHandle
import okio.FileSystem
import okio.SYSTEM
import okio.use
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FramePackTest {

    private val dir = tempDir().also { FileSystem.SYSTEM.createDirectories(it) }

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    private fun <T> open(bytes: ByteArray, block: (FileHandle) -> T): T {
        val path = dir / "pack"
        FileSystem.SYSTEM.write(path) { write(bytes) }
        return FileSystem.SYSTEM.openReadOnly(path).use(block)
    }

    private fun refused(bytes: ByteArray) = assertFailsWith<IllegalArgumentException> { open(bytes, FramePack::parse) }

    @Test
    fun `кадры читаются и идут по кругу`() = open(Pack().bytes()) { file ->
        val pack = FramePack.parse(file)
        assertEquals(listOf(320, 180, 3, 300), listOf(pack.width, pack.height, pack.steps, pack.roundMs))
        assertEquals(listOf(0L, 0L, 1L, 2L, 3L, 4L), listOf(0L, 99L, 100L, 299L, 300L, 400L).map(pack::stepAt))
        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), (0L..4L).map(pack::startOf))
        val buffer = ByteArray(pack.maxFrameBytes)
        assertEquals("k1", buffer.decodeToString(0, pack.read(file, 4, buffer)))
    }

    @Test
    fun `соседние шаги с одним кадром сливаются`() = open(Pack(steps = listOf(50 to 0, 100 to 0, 150 to 1, 200 to 0)).bytes()) { file ->
        val pack = FramePack.parse(file)
        assertEquals(3, pack.steps)
        assertEquals(listOf(0L, 100L, 150L), (0L..2L).map(pack::startOf))
    }

    @Test
    fun `битые пачки отвергаются`() {
        refused(ByteArray(0))
        refused(ByteArray(17))
        refused(Pack(magic = "RIFF").bytes())
        refused(Pack(version = 2).bytes())
        refused(Pack(width = 0).bytes())
        refused(Pack(height = 641).bytes())
        refused(Pack(stepCount = 0).bytes())
        refused(Pack(stepCount = 401).bytes())
        refused(Pack(stepCount = -1).bytes())
        refused(Pack(frameCount = 0).bytes())
        refused(Pack(frameCount = 400, stepCount = 400).bytes())
        refused(Pack(frameCount = -1).bytes())
        // время стоит, идёт назад, круг длиннее минуты
        refused(Pack(steps = listOf(0 to 0, 200 to 1, 300 to 2)).bytes())
        refused(Pack(steps = listOf(100 to 0, 100 to 1, 300 to 2)).bytes())
        refused(Pack(steps = listOf(100 to 0, 200 to 1, 60_001 to 2)).bytes())
        refused(Pack(steps = listOf(100 to 0, 200 to 1, 300 to 3)).bytes())
        refused(Pack(steps = listOf(100 to 0, 200 to 1, 300 to -1)).bytes())
        // кадры налезают на таблицы, вылезают за файл, пустые
        refused(Pack(shift = -1).bytes())
        refused(Pack(shift = 1).bytes())
        refused(Pack(tail = -1).bytes())
        refused(Pack(frames = listOf("k0", "", "k2").map { it.encodeToByteArray() }).bytes())
    }
}
