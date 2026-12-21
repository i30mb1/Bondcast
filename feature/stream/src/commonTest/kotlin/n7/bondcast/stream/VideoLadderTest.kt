package n7.bondcast.stream

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.bonding.LinkInfo
import n7.bondcast.settings.StreamSettings
import n7.srtla.abr.resolutionLadder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Лестница разрешений в эфире: что доходит до движка и что видит наблюдатель. */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoLadderTest {
    private val full = VideoSize(1920, 1080)
    private val events = ArrayList<Triple<VideoSize, VideoSize, String>>()
    private val asked = ArrayList<Int>()

    /** Ответ движка на следующую смену; null — смена не вышла. */
    private var answer: (Int) -> VideoSize? = { VideoSize(it * 16 / 9, it) }
    private var gate: CompletableDeferred<Unit>? = null
    private var tract: LiveResizeTract? = LiveResizeTract { height ->
        asked += height
        gate?.await()
        answer(height)
    }

    private val observer = object : StreamObserver {
        override fun onSessionStart(settings: StreamSettings) = Unit
        override fun onPhase(phase: StreamPhase) = Unit
        override fun onSecond(second: StreamSecond) = Unit
        override fun onLinks(links: List<LinkInfo>) = Unit
        override fun onBitrate(fromKbps: Int, toKbps: Int, reason: String) = Unit
        override fun onLimits(limits: StreamLimits) = Unit
        override fun onSessionEnd() = Unit
        override fun onVideoSize(from: VideoSize, to: VideoSize, reason: String) {
            events += Triple(from, to, reason)
        }
    }

    private val ladder = VideoLadder(full, resolutionLadder(24), observer) { tract }
    private var nanos = 1_000_000_000L

    private fun TestScope.hold(seconds: Double, kbps: Int, adapts: Boolean = true) {
        repeat((seconds * 5).toInt()) {
            nanos += 200_000_000L
            ladder.onSample(nanos, kbps, 0, adapts)
            advanceTimeBy(200)
            runCurrent()
        }
    }

    private fun TestScope.start() {
        backgroundScope.launch { ladder.run() }
        ladder.onConnected()
        runCurrent()
    }

    @Test
    fun `слабая сеть уменьшает кадр а хорошая возвращает`() = runTest {
        start()
        hold(5.0, 250)
        hold(16.0, 1_000)
        assertEquals(listOf(720, 1_080), asked)
        assertEquals(
            listOf(Triple(full, VideoSize(1280, 720), "down"), Triple(VideoSize(1280, 720), full, "up")),
            events,
        )
    }

    @Test
    fun `автобитрейт выключили и кадр снова полный`() = runTest {
        start()
        hold(5.0, 250)
        hold(0.2, 250, adapts = false)
        assertEquals(listOf(720, 1_080), asked)
    }

    /** Следующие [times] смен не выйдут, дальше — как обычно. */
    private fun failNext(times: Int) {
        var left = times
        answer = { height -> if (left-- > 0) null else VideoSize(height * 16 / 9, height) }
    }

    @Test
    fun `смена не вышла и её повторяют`() = runTest {
        start()
        failNext(1)
        hold(5.0, 250)
        assertEquals(listOf(720), asked)
        hold(6.0, 250)
        assertEquals(listOf(720, 720), asked)
        assertEquals(listOf(Triple(full, full, "failed"), Triple(full, VideoSize(1280, 720), "down")), events)
    }

    @Test
    fun `неудача подъёма не оставляет малый кадр на хорошей сети`() = runTest {
        start()
        hold(5.0, 250)
        failNext(1)
        hold(600.0, 4_000)
        assertEquals(listOf(720, 1_080, 1_080), asked)
        assertEquals(Triple(VideoSize(1280, 720), full, "up"), events.last())
    }

    @Test
    fun `смена дважды не вышла и кадр снова полный до конца сеанса`() = runTest {
        start()
        hold(10.0, 150)
        assertEquals(listOf(720, 540), asked)
        failNext(2)
        hold(22.0, 450)
        // 540 → 720 не вышло дважды: лестница сдаётся, но сначала возвращает полный кадр, а не оставляет 540
        assertEquals(listOf(720, 540, 720, 720, 1_080), asked)
        assertEquals(Triple(VideoSize(960, 540), full, "up"), events.last())
        hold(60.0, 150)
        hold(60.0, 1_000)
        assertEquals(5, asked.size)
    }

    @Test
    fun `неудачи на разных соединениях не копятся`() = runTest {
        start()
        answer = { null }
        // смену оборвал разрыв, о котором контроллер ещё не знал: неудача пришлась на старое соединение
        hold(5.0, 250)
        ladder.onConnected()
        hold(5.0, 250)
        assertEquals(listOf(720, 720), asked)
        answer = { VideoSize(it * 16 / 9, it) }
        hold(6.0, 250)
        assertEquals(listOf(720, 720, 720), asked)
        assertEquals(Triple(full, VideoSize(1280, 720), "down"), events.last())
    }

    @Test
    fun `обрыв посреди смены и новое соединение с полного кадра`() = runTest {
        start()
        gate = CompletableDeferred()
        hold(5.0, 250)
        assertEquals(listOf(720), asked)
        // соединение оборвалось, движок начал новое с полного кадра, а старая смена только теперь ответила
        ladder.onConnected()
        gate?.complete(Unit)
        gate = null
        runCurrent()
        assertTrue(events.isEmpty(), "$events")
        hold(5.0, 250)
        assertEquals(listOf(720, 720), asked)
        assertEquals(listOf(Triple(full, VideoSize(1280, 720), "down")), events)
    }

    @Test
    fun `кадр стоймя меряется короткой стороной`() = runTest {
        val upright = VideoLadder(VideoSize(1080, 1920), resolutionLadder(24), observer) { tract }
        answer = { VideoSize(it, it * 16 / 9) }
        backgroundScope.launch { upright.run() }
        upright.onConnected()
        runCurrent()
        repeat(25) {
            nanos += 200_000_000L
            upright.onSample(nanos, 250, 0, adapts = true)
            runCurrent()
        }
        assertEquals(listOf(720), asked)
        assertEquals(listOf(Triple(VideoSize(1080, 1920), VideoSize(720, 1280), "down")), events)
    }

    @Test
    fun `платформа не умеет и лестница молчит`() = runTest {
        tract = null
        start()
        hold(30.0, 150)
        assertTrue(asked.isEmpty() && events.isEmpty())
    }
}
