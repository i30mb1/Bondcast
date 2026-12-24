package n7.bondcast.stream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LinkWatchTest {

    private var confirmed: Long? = null
    private var videoKbps: Int? = null

    private fun TestScope.watch() = LinkWatch(phase, links, load = { false }, { confirmed }, backgroundScope, testTimeSource, { videoKbps })

    private fun TestScope.pass(seconds: Int) {
        testScheduler.advanceTimeBy(seconds * 1_000L)
        testScheduler.runCurrent()
    }

    private val phase = MutableStateFlow<StreamPhase>(StreamPhase.Idle)
    private val links = MutableStateFlow(listOf(link(Transport.CELLULAR), link(Transport.WIFI, works = false)))

    @Test
    fun `весь путь от старта до конца эфира`() = runTest {
        val watch = watch()
        pass(60)
        assertEquals(LinkSignal.OFF, watch.signal.value)
        assertEquals(emptyMap(), watch.networks.value)

        phase.value = StreamPhase.Connecting
        pass(1)
        assertEquals(LinkSignal.OFF, watch.signal.value)
        phase.value = StreamPhase.Live(0)
        pass(1)
        assertEquals(LinkSignal.GOOD, watch.signal.value)

        // Wi-Fi в кафе: сеть есть, сервер через неё не отвечает
        pass(10)
        assertEquals(LinkSignal.WARN, watch.signal.value)
        val shown = assertNotNull(watch.notice.value)
        assertEquals(NetworkNotice.NoUse(Transport.WIFI, setOf(Transport.CELLULAR)), shown.notice)
        watch.dismiss(shown)
        assertNull(watch.notice.value)
        pass(60)
        assertNull(watch.notice.value)

        phase.value = StreamPhase.Retrying(1, null)
        pass(0)
        assertEquals(LinkSignal.BAD, watch.signal.value)
        phase.value = StreamPhase.Connecting
        pass(0)
        assertEquals(LinkSignal.BAD, watch.signal.value)

        phase.value = StreamPhase.Idle
        pass(0)
        assertEquals(LinkSignal.OFF, watch.signal.value)
        assertEquals(emptyMap(), watch.networks.value)
    }

    @Test
    fun `пропали все сети и кнопка желтеет не дожидаясь обрыва`() = runTest {
        val watch = watch()
        links.value = listOf(link(Transport.CELLULAR))
        phase.value = StreamPhase.Live(0)
        pass(2)
        assertEquals(LinkSignal.GOOD, watch.signal.value)
        links.value = emptyList()
        pass(1)
        assertEquals(LinkSignal.WARN, watch.signal.value)
        assertEquals(LinkHeadline.NO_NETWORK, watch.headline())
    }

    @Test
    fun `сети пропали и полоска не показывает прежнюю картинку`() = runTest {
        val watch = watch()
        links.value = listOf(link(Transport.CELLULAR))
        phase.value = StreamPhase.Live(0)
        videoKbps = 6_000
        pass(2)
        assertEquals(ViewerPicture.GREAT, watch.picture.value)
        // тоннель: соединение ещё числится живым, битрейт прежний
        links.value = emptyList()
        pass(1)
        assertEquals(ViewerPicture.NONE, watch.picture.value)
        // вышли, но картинка пока стоит, чтобы дошёл голос
        links.value = listOf(link(Transport.CELLULAR))
        videoKbps = 0
        pass(3)
        assertEquals(ViewerPicture.AWFUL, watch.picture.value)
    }

    @Test
    fun `эфир без бондинга сетей не показывает и это не беда`() = runTest {
        val watch = watch()
        links.value = emptyList()
        phase.value = StreamPhase.Live(0)
        pass(60)
        assertEquals(LinkSignal.GOOD, watch.signal.value)
        assertEquals(LinkHeadline.GOOD, watch.headline())
    }

    @Test
    fun `ни разу не вышедший эфир не оборвался`() = runTest {
        val watch = watch()
        links.value = emptyList()
        repeat(3) {
            phase.value = StreamPhase.Connecting
            pass(3)
            phase.value = StreamPhase.Retrying(it + 1, null)
            pass(3)
        }
        assertEquals(LinkSignal.BAD, watch.signal.value)
        assertEquals(LinkHeadline.NO_CONNECTION, watch.headline())

        phase.value = StreamPhase.Live(0)
        pass(3)
        phase.value = StreamPhase.Retrying(1, null)
        pass(0)
        assertEquals(LinkHeadline.BROKEN, watch.headline())
        // новый эфир начинает с чистого листа
        phase.value = StreamPhase.Idle
        pass(1)
        assertTrue(watch.reached.value)
        phase.value = StreamPhase.Connecting
        pass(0)
        assertFalse(watch.reached.value)
    }

    @Test
    fun `итог одного соединения остаётся после эфира и обнуляется с новым`() = runTest {
        val watch = watch()
        links.value = emptyList()
        phase.value = StreamPhase.Live(0)
        confirmed = 15_000_000
        pass(2)
        phase.value = StreamPhase.Idle
        confirmed = null
        pass(5)
        assertEquals(15_000_000, watch.singleBytes)
        phase.value = StreamPhase.Connecting
        pass(1)
        assertEquals(0, watch.singleBytes)
    }

    private fun LinkWatch.headline() =
        linkHeadline(phase.value, signal.value, reached.value, bonded.value, networks.value.values, weak.value, onlyWifi(networks.value.keys))
}
