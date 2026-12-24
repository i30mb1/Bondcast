package n7.bondcast.memes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
    private var place: MemePlace? = null

    private val api = object : MemeApi {
        override suspend fun list(server: MemeServer, rewards: List<RewardInfo>?, have: Int): ListReply {
            asked += rewards
            return ListReply.Known(MemeList("v", listOf(meme("r1", sound = bytes.asMemeFile()))))
        }

        override suspend fun file(server: MemeServer, file: MemeFile, offset: Long, sink: FileSink): FileReply {
            sink.write(bytes, bytes.size)
            return FileReply.DONE
        }

        override suspend fun isFree(server: MemeServer) = true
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
