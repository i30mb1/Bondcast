package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.settings.MemePlace
import n7.bondcast.settings.StreamSettings
import okio.FileSystem
import okio.SYSTEM
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MemeControllerImplTest {

    private val dir = tempDir()

    @AfterTest
    fun clean() = FileSystem.SYSTEM.deleteRecursively(dir)

    private val bytes = "звук".encodeToByteArray()
    private val settings = MutableStateFlow(StreamSettings(host = "203.0.113.7", telemetryPassword = "k7m2pqrs", memesVolume = 0.4f))

    /** Награды каждого запроса списка. */
    private val asked = ArrayList<List<RewardInfo>?>()
    private val volumes = ArrayList<Float>()
    private var isReady = false
    private var isFree = true
    private var place: MemePlace? = null

    private var list = listOf(meme("r1", sound = bytes.asMemeFile()))

    /** Что показали и прочли. */
    private val read = ArrayList<String>()
    private val messages = object : ViewerMessages {
        override fun of(userName: String, text: String) = if (text.isEmpty()) null else message("$userName: $text")
        override suspend fun sample() = message("образец")

        private fun message(what: String) = object : ViewerMessage {
            override val durationMs = 1_000L
            override val isDelivered = true
            override fun prepare() = Unit
            override fun close() = Unit
            override suspend fun play(volume: Float, withCard: Boolean, withChime: Boolean) {
                read += "$what $volume"
                delay(durationMs)
            }
        }
    }

    private val api = object : MemeApi {
        override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
            asked += rewards
            return ListReply.Known(MemeList("v", list))
        }

        override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
            sink.write(bytes, bytes.size)
            return FileReply.DONE
        }

        override suspend fun isFree(server: MemeServer) = isFree
    }

    private val player = object : MemePlayer {
        override fun keepReady(on: Boolean) {
            isReady = on
        }

        override fun place(at: MemePlace) {
            place = at
        }

        override suspend fun firstFrame(meme: Meme): ByteArray = meme.reward.encodeToByteArray()

        override fun prepare(meme: Meme) = object : PreparedMeme {
            override val timings = MemeTimings()
            override fun close() = Unit
            override suspend fun play(volume: Float) {
                volumes += volume
                delay(meme.durationMs)
            }
        }
    }

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun controllerTest(block: suspend TestScope.(MemeController) -> Unit) = runTest {
        val scope: CoroutineScope = ownScope()
        val io = StandardTestDispatcher(testScheduler)
        val controller = MemeControllerImpl(
            scope = scope,
            settings = settings,
            library = { rewards ->
                MemeLibrary(scope, MemeFiles(FileSystem.SYSTEM, dir) { Long.MAX_VALUE }, api, io, { settings.first().memeServer() }, rewards)
            },
            queue = { volume, tell -> MemeQueue(scope, player, volume, testScheduler.timeSource, tell) },
            player = player,
            messages = messages,
        )
        after(0)
        block(controller)
        scope.cancel()
    }

    private fun order(id: String) = RewardOrder(id, "r1", "Вжух", "Вася", 1_000, 1_000, 2_000)

    @Test
    fun `от списка до эфира`() = controllerTest { memes ->
        assertEquals(MemesState(), memes.state.value)
        memes.refresh()
        after(100)
        assertEquals(LibraryState.Ready(1), memes.state.value.library)
        assertEquals(listOf(MemeItem("r1", "Мем r1")), memes.state.value.items)
        assertEquals(false, isReady)
        memes.air(AirState.LIVE)
        memes.order(order("o1"))
        memes.order(order("o2"))
        after(10)
        assertEquals(true, isReady)
        assertEquals(MemeOnAir("Мем r1", "Вася", hasSound = true), memes.state.value.playing)
        assertEquals(1, memes.state.value.waiting)
        assertEquals(listOf(0.4f), volumes)
        memes.stop()
        after(10)
        assertNull(memes.state.value.playing)
        assertEquals(0, memes.state.value.waiting)
        memes.air(AirState.OFF)
        after(10)
        assertEquals(false, isReady)
    }

    @Test
    fun `награда без файла читает заказ и образец для пробы`() = controllerTest { memes ->
        list = listOf(meme("r1", 0, sound = null).copy(speak = true), meme("r2", sound = bytes.asMemeFile()))
        memes.refresh()
        after(100)
        assertEquals(LibraryState.Ready(2), memes.state.value.library)
        assertEquals(listOf("r1", "r2"), memes.state.value.items.map { it.rewardId })
        memes.tryOut("r1")
        after(2_000)
        assertEquals(listOf("образец 0.4"), read)
        memes.air(AirState.LIVE)
        memes.order(order("o1").copy(text = "Привет"))
        after(100)
        assertEquals(MemeOnAir("Мем r1", "Вася", hasSound = true), memes.state.value.playing)
        after(2_000)
        // награде без чтения текст зрителя не нужен
        memes.order(order("o2").copy(rewardId = "r2", text = "Не читать"))
        after(2_000)
        assertEquals(listOf("образец 0.4", "Вася: Привет 0.4"), read)
        settings.value = settings.value.copy(memesEnabled = false)
        after(10)
        memes.order(order("o3").copy(text = "Мемы выключены"))
        after(2_000)
        assertEquals(2, read.size)
    }

    @Test
    fun `чтение вслух переключают и посреди эфира`() = controllerTest { memes ->
        list = listOf(meme("r1", sound = bytes.asMemeFile()), meme("r2", 0, sound = null).copy(speak = true))
        memes.refresh()
        after(100)
        memes.air(AirState.LIVE)
        val fates = ArrayList<MemeOutcome>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { memes.outcomes.collect(fates::add) }
        var number = 0
        fun say(reward: String) {
            memes.order(order("o${number++}").copy(rewardId = reward, text = reward))
            after(3_000)
        }
        // r3 на телефоне ещё нет: файла у неё тоже нет, и ждать конца эфира незачем
        memes.speak(setOf("r1", "r3"))
        say("r1")
        say("r2")
        say("r3")
        assertEquals(listOf("Вася: r1 0.4", "Вася: r3 0.4"), read)
        assertEquals(listOf(MemeFate.NO_MEME), fates.filter { it.rewardId == "r2" }.map { it.fate })
        memes.speak(emptySet())
        say("r1")
        say("r3")
        assertEquals(2, read.size)
        assertEquals(2, volumes.size)
        assertEquals(1, asked.size)
    }

    @Test
    fun `эффект ещё не скачан — сообщение читаем а заказ не засчитан`() = controllerTest { memes ->
        list = listOf(meme("r1", sound = bytes.asMemeFile()).copy(face = FaceMeme("vomit", everyone = false)), meme("r2", sound = bytes.asMemeFile()))
        isFree = false
        memes.refresh()
        after(100)
        assertEquals(emptyList(), memes.state.value.items)
        memes.air(AirState.LIVE)
        memes.speak(setOf("r1", "r2"))
        val fates = ArrayList<MemeOutcome>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { memes.outcomes.collect(fates::add) }
        for (reward in listOf("r1", "r2")) memes.order(order(reward).copy(rewardId = reward, text = reward))
        after(5_000)
        assertEquals(listOf("Вася: r1 0.4", "Вася: r2 0.4"), read)
        assertEquals(listOf("r1" to MemeFate.FAILED, "r2" to MemeFate.PLAYED), fates.filter { it.fate != MemeFate.STARTED }.map { it.rewardId to it.fate })
    }

    @Test
    fun `новое место сразу у плеера`() = controllerTest { memes ->
        assertEquals(MemePlace(), place)
        val corner = MemePlace(1f, 1f, 0.3f)
        settings.value = settings.value.copy(memesPlace = corner)
        after(10)
        assertEquals(corner, place)
        // мемов с картинкой нет — и примера нет
        assertNull(memes.sample())
    }

    @Test
    fun `пример для общего места — мем который на нём и встанет`() = controllerTest { memes ->
        fun picture(reward: String) = meme(reward, sound = null, frames = bytes.asMemeFile())
        list = listOf(picture("r1").copy(full = true), picture("r2").copy(place = MemePlace(1f, 1f, 0.3f)), picture("r3"))
        memes.refresh()
        after(100)
        assertEquals("r3", memes.sample()?.decodeToString())
    }

    @Test
    fun `новый список наград уходит панели сам и только раз`() = controllerTest { memes ->
        val rewards = listOf(RewardInfo("r1", "Вжух", 100, true))
        memes.rewards(rewards)
        after(100)
        memes.rewards(rewards)
        after(100)
        memes.rewards(null)
        after(100)
        assertEquals(listOf<List<RewardInfo>?>(rewards), asked)
        memes.refresh()
        after(100)
        assertEquals(listOf(rewards, null), asked)
    }

    @Test
    fun `выключенные мемы молчат и не качаются`() = controllerTest { memes ->
        memes.refresh()
        after(100)
        memes.air(AirState.LIVE)
        memes.order(order("o1"))
        after(10)
        settings.value = settings.value.copy(memesEnabled = false)
        after(10)
        assertNull(memes.state.value.playing)
        val fates = async(start = CoroutineStart.UNDISPATCHED) { memes.outcomes.first() }
        memes.order(order("o2"))
        after(10)
        assertEquals(MemeOutcome("o2", "r1", MemeFate.STOPPED), fates.await())
        memes.air(AirState.OFF)
        memes.refresh()
        after(100)
        assertEquals(1, volumes.size)
        assertEquals(1, asked.size)
        settings.value = settings.value.copy(memesEnabled = true)
        after(100)
        assertEquals(2, asked.size)
    }

    @Test
    fun `подключили другой сервер — библиотека обновляется`() = controllerTest {
        settings.value = settings.value.copy(streamName = "другой")
        settings.value = settings.value.copy(homeHost = "192.168.31.133")
        after(100)
        assertEquals(0, asked.size)
        settings.value = settings.value.copy(telemetryPassword = "другой-пароль")
        after(100)
        assertEquals(1, asked.size)
    }
}
