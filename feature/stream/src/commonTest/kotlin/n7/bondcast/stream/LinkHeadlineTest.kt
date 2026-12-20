package n7.bondcast.stream

import n7.bondcast.stream.NetworkState.CONNECTING
import n7.bondcast.stream.NetworkState.SILENT
import n7.bondcast.stream.NetworkState.SPARE
import n7.bondcast.stream.NetworkState.WORKS
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkHeadlineTest {

    private fun live(vararg states: NetworkState, weak: Boolean = false) =
        linkHeadline(StreamPhase.Live(0), LinkSignal.WARN, reached = true, bonded = true, states.toList(), weak)

    @Test
    fun `молчат все сети значит дело в сервере а не в кафе`() {
        assertEquals(LinkHeadline.SERVER_SILENT, live(SILENT, SILENT))
        assertEquals(LinkHeadline.SERVER_SILENT, live(SILENT))
        assertEquals(LinkHeadline.NO_USE, live(SILENT, WORKS))
    }

    @Test
    fun `хорошей связь зовём только когда её кто-то держит`() {
        assertEquals(LinkHeadline.GOOD, live(WORKS, SPARE))
        assertEquals(LinkHeadline.GOOD, live(WORKS, CONNECTING))
        assertEquals(LinkHeadline.CONNECTING, live(CONNECTING, SILENT))
        assertEquals(LinkHeadline.WEAK, live(WORKS, weak = true))
    }
}
