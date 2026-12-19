package n7.bondcast.logging

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionLogWriterTest {

    private val root = Path(SystemTemporaryDirectory, "session-log-test-${Random.nextLong().toULong()}")
    private val dump = Path(SystemTemporaryDirectory, "session-log-dump-${Random.nextLong().toULong()}.txt")

    /** Те же доли, что у настоящих пределов, но в тысячу раз меньше. */
    private val small = LogLimits(runs = 5, headBytes = 1_000, partBytes = 2_000, runBytes = 20_000, totalBytes = 60_000)

    @BeforeTest
    fun prepare() = SystemFileSystem.createDirectories(root)

    @AfterTest
    fun cleanup() {
        SystemFileSystem.list(root).forEach { SystemFileSystem.delete(it, mustExist = false) }
        SystemFileSystem.delete(root, mustExist = false)
        SystemFileSystem.delete(dump, mustExist = false)
    }

    private fun run(limits: LogLimits = small, vararg lines: String) = SessionLogWriter(root, limits).apply {
        lines.forEach(::append)
        close()
    }

    private fun dumped(maxBytes: Long = MAIL_LOG_BYTES, secrets: List<String> = emptyList()): String =
        assertNotNull(dumpLogs(root, dump, "шапка", secrets, maxBytes)).readText()

    private fun totalBytes() = SystemFileSystem.list(root).sumOf { it.size() }

    @Test
    fun `строки попадают в письмо`() {
        run(small, "первая", "вторая")

        val text = dumped()

        assertTrue(text.startsWith("шапка\n"))
        assertContains(text, "первая\nвторая\n")
    }

    @Test
    fun `начало длинного запуска сохраняется и вытесняется середина`() {
        val writer = SessionLogWriter(root, small)
        repeat(5_000) { writer.append("строка номер $it") }
        writer.close()

        val size = totalBytes()
        assertTrue(size <= small.runBytes + small.partBytes, "запуск разросся: $size")
        assertTrue(size >= small.runBytes / 2, "храним слишком мало: $size")
        val text = dumped()
        assertContains(text, "строка номер 0\n")
        assertContains(text, "строка номер 4999\n")
        assertFalse(text.contains("строка номер 500\n"))
        assertEquals(1, Regex("пропущено").findAll(text).count(), "пропуск должен быть отмечен один раз")
    }

    @Test
    fun `хранятся пять последних запусков`() {
        repeat(8) { run(small, "запуск $it") }

        val runs = logRuns(root)

        assertEquals(5, runs.size)
        assertEquals("запуск 3\n", runs.first().parts.single().path.readText())
        assertEquals("запуск 7\n", runs.last().parts.single().path.readText())
    }

    @Test
    fun `общий предел держится а начала старых запусков остаются`() {
        repeat(5) { number ->
            val writer = SessionLogWriter(root, small)
            repeat(3_000) { writer.append("запуск $number строка $it") }
            writer.close()
        }

        assertTrue(totalBytes() <= small.totalBytes, "всего ${totalBytes()}")
        val runs = logRuns(root)
        assertEquals(5, runs.size)
        runs.forEachIndexed { number, run ->
            assertTrue(run.parts.first().path.readText().startsWith("запуск $number строка 0\n"))
        }
    }

    @Test
    fun `лог длинного эфира на настоящих пределах`() {
        // 12 часов по 10 строк в секунду — порядка 40 МБ
        val writer = SessionLogWriter(root)
        val tail = "x".repeat(80)
        repeat(432_000) { writer.append("12-19 11:35:01.123 I/StreamSession( 1234): $it $tail") }
        writer.close()

        assertTrue(totalBytes() in (17L shl 20)..(21L shl 20), "на диске ${totalBytes()}")
        dumped()
        assertTrue(dump.size() in (7L shl 20)..(8L shl 20) + 1_000, "в письме ${dump.size()}")
    }

    @Test
    fun `в письме текущий и прошлый запуск по порядку`() {
        run(small, "позапрошлый")
        run(small, "прошлый")
        run(small, "текущий")

        val text = dumped()

        assertFalse(text.contains("позапрошлый"))
        assertTrue(text.indexOf("прошлый\n") in 0..<text.indexOf("текущий\n"), text)
    }

    @Test
    fun `письмо держится в пределе и берёт начало и конец обоих запусков`() {
        repeat(2) { number ->
            val writer = SessionLogWriter(root, small)
            repeat(1_000) { writer.append("запуск $number строка $it") }
            writer.close()
        }

        val text = dumped(maxBytes = 6_000)

        assertTrue(text.encodeToByteArray().size < 6_500, "письмо ${text.encodeToByteArray().size}")
        for (number in 0..1) {
            assertContains(text, "запуск $number строка 0\n")
            assertContains(text, "запуск $number строка 999\n")
        }
        assertEquals(2, Regex("пропущено \\d+ КБ").findAll(text).count())
        assertTrue(text.lines().filter { it.startsWith("запуск") }.all { Regex("запуск \\d строка \\d+").matches(it) }, "обрезанные строки")
    }

    @Test
    fun `короткий запуск уступает место длинному`() {
        run(small, "коротко")
        val writer = SessionLogWriter(root, small)
        repeat(1_000) { writer.append("запуск 1 строка $it") }
        writer.close()

        val size = dumped(maxBytes = 6_000).encodeToByteArray().size

        assertTrue(size > 5_500, "длинному досталась только половина: $size")
    }

    @Test
    fun `файлы прежней версии попадают в письмо после обновления`() {
        Path(root, "session.1.log").writeText("раньше\n")
        Path(root, "session.log").writeText("упало здесь\n")

        run(small, "после обновления")

        assertContains(dumped(), "раньше\nупало здесь\n")
        assertTrue(SystemFileSystem.list(root).none { it.name.startsWith("session") })
    }

    @Test
    fun `секреты вырезаны и из шапки и из строк`() {
        run(small, "пароль hunter2000 в строке")

        val text = assertNotNull(dumpLogs(root, dump, "шапка hunter2000", listOf("hunter2000"))).readText()

        assertFalse(text.contains("hunter2000"))
    }

    @Test
    fun `без записей письма нет`() = assertNull(dumpLogs(root, dump, "шапка", emptyList()))
}
