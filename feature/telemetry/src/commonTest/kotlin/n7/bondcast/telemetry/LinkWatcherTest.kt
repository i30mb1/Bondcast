package n7.bondcast.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkWatcherTest {

    private val watcher = LinkWatcher()

    private fun events(vararg links: Pair<Int, Boolean>) =
        watcher.update(links.map { (id, alive) -> testLink(id, alive) }).map { "${it.event} ${it.link.id}" }

    @Test
    fun `сеть появилась зависла ожила и пропала`() {
        // новый линк сначала регистрируется — это не зависание и не возвращение
        assertEquals(listOf("link_up 1"), events(1 to false))
        assertEquals(emptyList(), events(1 to true))
        assertEquals(listOf("link_up 2"), events(1 to true, 2 to true))
        assertEquals(listOf("link_dead 1"), events(1 to false, 2 to true))
        assertEquals(emptyList(), events(1 to false, 2 to true))
        assertEquals(listOf("link_back 1"), events(1 to true, 2 to true))
        assertEquals(listOf("link_down 2"), events(1 to true))
    }

    @Test
    fun `сеть ушла в запас и вернулась`() {
        events(1 to true, 2 to true)
        fun second(spare: Boolean) = watcher.update(listOf(testLink(1), testLink(2, spare = spare))).map { "${it.event} ${it.link.id}" }
        assertEquals(listOf("link_spare 2"), second(spare = true))
        assertEquals(emptyList(), second(spare = true))
        assertEquals(listOf("link_work 2"), second(spare = false))
    }
}
