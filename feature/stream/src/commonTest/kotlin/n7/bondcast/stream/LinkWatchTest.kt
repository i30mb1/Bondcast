package n7.bondcast.stream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class LinkWatchTest {

    private val phase = MutableStateFlow<StreamPhase>(StreamPhase.Idle)
    private val links = MutableStateFlow(listOf(link(Transport.CELLULAR), link(Transport.WIFI, works = false)))

    @Test
    fun `весь путь от старта до конца эфира`() = runTest {
        val watch = LinkWatch(phase, links, load = { false }, backgroundScope, testTimeSource)
        fun pass(seconds: Int) {
            testScheduler.advanceTimeBy(seconds * 1_000L)
            testScheduler.runCurrent()
        }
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
}
