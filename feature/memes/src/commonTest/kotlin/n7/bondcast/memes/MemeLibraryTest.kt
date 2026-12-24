package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import n7.bondcast.settings.TelemetryAddress
import okio.FileSystem
import okio.SYSTEM
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MemeLibraryTest {

    private val dir = tempDir()

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    private val one = "первый файл".encodeToByteArray()
    private val two = "второй файл длиннее".encodeToByteArray()

    private var free = Long.MAX_VALUE
    private var server: MemeServer? = MemeServer(TelemetryAddress("10.0.0.2", 5000), "secret")

    /** Сервер с настоящими байтами: отдаёт по байту в миллисекунду, если [slow]. */
    private inner class FakeApi : MemeApi {
        val stored = HashMap<String, ByteArray>()
        val asked = ArrayList<String>()
        var replies = ArrayDeque<ListReply>()
        var reply: ListReply = ListReply.PanelOff
        var isFree = true
        var slow = false

        /** Столько байт за раз, потом обрыв. */
        var tearsAfter = Int.MAX_VALUE
        val answers = ArrayDeque<FileReply>()

        /** После отмены ещё 100 мс занята. */
        var lingers = false
        private var active = 0
        var mostAtOnce = 0
        var lists = 0

        fun serve(vararg memes: Pair<String, ByteArray>, version: String = "v") {
            memes.forEach { (_, bytes) -> stored[bytes.asMemeFile().sha256] = bytes }
            reply = ListReply.Known(MemeList(version, memes.map { (reward, bytes) -> meme(reward, sound = bytes.asMemeFile()) }))
        }

        override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
            lists++
            delay(1)
            return replies.removeFirstOrNull() ?: reply
        }

        override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
            asked += "${file.sha256.take(4)}+$offset"
            answers.removeFirstOrNull()?.let { return it }
            val bytes = stored[file.sha256] ?: return FileReply.GONE
            if (offset > bytes.size) return FileReply.PAST_END
            mostAtOnce = maxOf(mostAtOnce, ++active)
            try {
                bytes.drop(offset.toInt()).take(tearsAfter).forEach {
                    if (slow) delay(1)
                    sink.write(byteArrayOf(it), 1)
                }
            } finally {
                if (lingers) withContext(NonCancellable) { delay(100) }
                active--
            }
            return if (bytes.size - offset > tearsAfter) FileReply.SILENT else FileReply.DONE
        }

        override suspend fun isFree(server: MemeServer): Boolean = isFree
    }

    private inner class Rig(val test: TestScope, val scope: CoroutineScope, val api: FakeApi) {
        val files = MemeFiles(FileSystem.SYSTEM, dir) { free }
        val library = library()
        val state get() = library.content.value.state
        val rewards get() = library.content.value.memes.map { it.reward }

        /** Ещё один запуск приложения на том же диске. */
        fun library(maxBytes: Long = 1_000) = MemeLibrary(
            scope, files, api, StandardTestDispatcher(test.testScheduler), { server }, { null }, maxBytes,
        )

        fun after(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun refresh(allowMetered: Boolean = false) {
            library.refresh(allowMetered)
            after(60_000)
        }

        fun onDisk() = FileSystem.SYSTEM.list(dir).map { it.name }.toSet()
    }

    private fun libraryTest(block: suspend Rig.() -> Unit) = runTest {
        val scope = ownScope()
        Rig(this, scope, FakeApi()).apply { after(0) }.block()
        scope.cancel()
    }

    private fun failed(reason: LibraryFailure) = LibraryState.Failed(reason)

    private fun ByteArray.name() = asMemeFile().sha256

    @Test
    fun `скачалось и переживает перезапуск`() = libraryTest {
        assertEquals(LibraryState.Empty, state)
        api.serve("a" to one, "b" to two)
        refresh()
        assertEquals(LibraryState.Ready(2), state)
        assertEquals(setOf(one.name(), two.name(), "memes.json"), onDisk())
        val next = library()
        after(0)
        assertEquals(LibraryState.Ready(2), next.content.value.state)
        assertEquals(library.content.value.memes, next.content.value.memes)
        // второй раз качать нечего
        api.asked.clear()
        refresh()
        assertEquals(emptyList(), api.asked)
    }

    @Test
    fun `пропавший файл — мема нет пока не скачается снова`() = libraryTest {
        api.serve("a" to one, "b" to two)
        refresh()
        FileSystem.SYSTEM.delete(dir / one.name())
        val next = library()
        after(0)
        assertEquals(listOf("b"), next.content.value.memes.map { it.reward })
        next.refresh(false)
        after(1_000)
        assertEquals(listOf("a", "b"), next.content.value.memes.map { it.reward })
    }

    @Test
    fun `обрывы — докачивает с того же места`() = libraryTest {
        api.serve("a" to one)
        api.tearsAfter = 7
        refresh()
        assertEquals(LibraryState.Ready(1), state)
        val hash = one.name().take(4)
        assertEquals(listOf("$hash+0", "$hash+7", "$hash+14"), api.asked)
        assertEquals(one.decodeToString(), files.read(one.asMemeFile()).decodeToString())
    }

    @Test
    fun `сервер замолчал — прежние мемы в деле`() = libraryTest {
        api.serve("a" to one)
        refresh()
        api.serve("b" to two)
        repeat(20) { api.answers += FileReply.SILENT }
        refresh()
        assertEquals(failed(LibraryFailure.NO_ANSWER), state)
        assertEquals(listOf("a"), rewards)
        assertEquals(5, api.asked.count { it.startsWith(two.name().take(4)) })
    }

    @Test
    fun `чужой файл выбрасывается и качается заново`() = libraryTest {
        api.serve("a" to one)
        FileSystem.SYSTEM.write(dir / "${one.name()}.part") { write(ByteArray(5)) }
        refresh()
        assertEquals(LibraryState.Ready(1), state)
        assertEquals(listOf("+5", "+0"), api.asked.map { it.drop(4) })
    }

    @Test
    fun `файл упорно чужой — список не применяется`() = libraryTest {
        api.serve("a" to one)
        api.stored[one.name()] = ByteArray(one.size)
        refresh()
        assertEquals(failed(LibraryFailure.BROKEN_FILE), state)
        assertEquals(2, api.asked.size)
        assertEquals(emptyList(), rewards)
        assertEquals(emptySet(), onDisk())
    }

    @Test
    fun `смена списка — прежние играют до конца закачки а лишнее потом удаляется`() = libraryTest {
        api.serve("a" to one)
        refresh()
        api.serve("a" to one, "b" to two)
        api.slow = true
        library.refresh(false)
        after(10)
        assertEquals(LibraryState.Loading(1, 2), state)
        assertEquals(listOf("a"), rewards)
        after(100)
        assertEquals(listOf("a", "b"), rewards)
        api.serve("b" to two)
        refresh()
        assertEquals(LibraryState.Ready(1), state)
        assertEquals(setOf(two.name(), "memes.json"), onDisk())
        api.serve()
        refresh()
        assertEquals(LibraryState.Empty, state)
        assertEquals(setOf("memes.json"), onDisk())
    }

    @Test
    fun `список сменился посреди закачки — берёт новый`() = libraryTest {
        api.serve("b" to two)
        api.replies += ListReply.Known(MemeList("old", listOf(meme("a", sound = one.asMemeFile()))))
        refresh()
        assertEquals(LibraryState.Ready(1), state)
        assertEquals(listOf("b"), rewards)
        assertEquals(2, api.lists)
    }

    @Test
    fun `эфир останавливает закачку а после него она продолжается`() = libraryTest {
        api.serve("a" to one)
        api.slow = true
        library.refresh(false)
        after(8)
        library.hold(true)
        after(60_000)
        assertEquals(LibraryState.Empty, state)
        assertEquals(1, api.asked.size)
        val part = files.partSize(one.asMemeFile())
        assertEquals(true, part in 1 until one.size, "$part")
        library.hold(false)
        after(60_000)
        assertEquals(LibraryState.Ready(1), state)
        assertEquals("+$part", api.asked.last().drop(4))
    }

    @Test
    fun `обновить во время эфира — обновится после`() = libraryTest {
        api.serve("a" to one)
        library.hold(true)
        refresh()
        assertEquals(0, api.lists)
        library.hold(false)
        after(1_000)
        assertEquals(LibraryState.Ready(1), state)
        // не просили — после следующего эфира сервер не беспокоим
        library.hold(true)
        library.hold(false)
        after(1_000)
        assertEquals(1, api.lists)
    }

    @Test
    fun `по сотовой только с согласия`() = libraryTest {
        api.serve("a" to one)
        api.isFree = false
        FileSystem.SYSTEM.write(dir / "${one.name()}.part") { write(one, 0, 5) }
        refresh()
        assertEquals(LibraryState.NeedsConsent(one.size - 5L), state)
        assertEquals(emptyList(), api.asked)
        // согласие переживает новый список наград и эфир посреди закачки
        api.slow = true
        library.refresh(true)
        after(5)
        library.refresh(false)
        after(5)
        library.hold(true)
        library.hold(false)
        after(1_000)
        assertEquals(LibraryState.Ready(1), state)
        // но не следующую закачку
        api.serve("b" to two)
        refresh()
        assertEquals(LibraryState.NeedsConsent(two.size.toLong()), state)
    }

    @Test
    fun `вышли из дома посреди закачки`() = libraryTest {
        api.serve("a" to one, "b" to two)
        api.slow = true
        library.refresh(false)
        after(10)
        api.isFree = false
        after(1_000)
        assertEquals(LibraryState.NeedsConsent(two.size.toLong()), state)
        assertEquals(1, api.asked.size)
    }

    @Test
    fun `место и предел`() = libraryTest {
        api.serve("a" to one, "b" to two)
        free = 100L * 1024 * 1024
        refresh()
        assertEquals(failed(LibraryFailure.NO_SPACE), state)
        free = Long.MAX_VALUE
        val small = library(maxBytes = one.size.toLong())
        small.refresh(false)
        after(1_000)
        assertEquals(failed(LibraryFailure.TOO_BIG), small.content.value.state)
        assertEquals(emptyList(), api.asked)
    }

    @Test
    fun `отказы сервера`() = libraryTest {
        api.serve("a" to one)
        refresh()
        val refusals = mapOf(
            ListReply.PanelOff to LibraryFailure.PANEL_OFF,
            ListReply.WrongPassword to LibraryFailure.WRONG_PASSWORD,
            ListReply.OldServer to LibraryFailure.OLD_SERVER,
            ListReply.Silent("обрыв") to LibraryFailure.NO_ANSWER,
        )
        refusals.forEach { (reply, reason) ->
            api.reply = reply
            refresh()
            assertEquals(failed(reason), state)
        }
        server = null
        refresh()
        assertEquals(failed(LibraryFailure.NO_SERVER), state)
        assertEquals(listOf("a"), rewards)
        // один обрыв — ещё не отказ
        server = MemeServer(TelemetryAddress("10.0.0.2", 5000), "secret")
        api.serve("a" to one)
        api.replies += ListReply.Silent("обрыв")
        refresh()
        assertEquals(LibraryState.Ready(1), state)
    }

    @Test
    fun `обновили дважды подряд — в файл пишет одна закачка`() = libraryTest {
        api.serve("a" to one)
        api.slow = true
        // отменённая закачка замолкает не сразу: диск и сеть доделывают своё
        api.lingers = true
        library.refresh(false)
        after(5)
        library.refresh(false)
        after(1)
        library.refresh(false)
        after(10_000)
        assertEquals(LibraryState.Ready(1), state)
        assertEquals(1, api.mostAtOnce)
    }
}
