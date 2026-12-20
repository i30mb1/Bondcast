package n7.bondcast.stream

import n7.bondcast.stream.NetworkState.CONNECTING
import n7.bondcast.stream.NetworkState.SILENT
import n7.bondcast.stream.NetworkState.SPARE
import n7.bondcast.stream.NetworkState.WORKS
import n7.srtla.scheduler.Transport.CELLULAR
import n7.srtla.scheduler.Transport.WIFI
import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class NetworkNoticesTest {

    private val notices = NetworkNotices()
    private var second = 0

    /** Столько секунд подряд сети в одном состоянии; записка, если за это время появилась. */
    private fun hold(seconds: Int, vararg states: Pair<Transport, NetworkState>, live: Boolean = true): NetworkNotice? {
        val shown = List(seconds) { notices.update(second++.seconds, live, states.toMap()) }.filterNotNull()
        return shown.also { assertEquals(it.distinct(), it, "повтор") }.let { it.singleOrNull() ?: check(it.isEmpty()).let { null } }
    }

    private fun started() {
        assertEquals(NetworkNotice.Working(setOf(WIFI, CELLULAR)), hold(6, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `в начале эфира говорит какие сети работают и только один раз`() {
        started()
        assertNull(hold(600, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `сеть на подхвате тоже работает`() {
        assertEquals(NetworkNotice.Working(setOf(WIFI, CELLULAR)), hold(6, WIFI to WORKS, CELLULAR to SPARE))
        assertNull(hold(60, WIFI to SPARE, CELLULAR to WORKS))
    }

    @Test
    fun `ждёт пока вторая сеть подключится`() {
        assertNull(hold(6, WIFI to CONNECTING, CELLULAR to WORKS))
        assertEquals(NetworkNotice.Working(setOf(WIFI, CELLULAR)), hold(2, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `в кафе сразу говорит что толку от сети нет`() {
        assertEquals(NetworkNotice.NoUse(WIFI, setOf(CELLULAR)), hold(6, WIFI to SILENT, CELLULAR to WORKS))
        assertNull(hold(600, WIFI to SILENT, CELLULAR to WORKS))
        assertEquals(NetworkNotice.Back(WIFI, setOf(CELLULAR)), hold(10, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `короткая пропажа до экрана не доходит`() {
        started()
        assertNull(hold(4, CELLULAR to WORKS))
        assertNull(hold(60, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `сеть пропала и вернулась`() {
        started()
        assertEquals(NetworkNotice.Lost(WIFI, setOf(CELLULAR)), hold(10, CELLULAR to WORKS))
        assertEquals(NetworkNotice.Back(WIFI, setOf(CELLULAR)), hold(10, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `о мигающей сети не твердит но итог не теряет`() {
        started()
        hold(10, CELLULAR to WORKS)
        hold(10, WIFI to WORKS, CELLULAR to WORKS)
        // вторая пропажа за минуту: пока молчим
        assertNull(hold(100, CELLULAR to WORKS))
        // три минуты прошли, а сети всё нет
        assertEquals(NetworkNotice.Lost(WIFI, setOf(CELLULAR)), hold(100, CELLULAR to WORKS))
    }

    @Test
    fun `новая сеть посреди эфира`() {
        assertEquals(NetworkNotice.Working(setOf(CELLULAR)), hold(6, CELLULAR to WORKS))
        assertNull(hold(3, WIFI to CONNECTING, CELLULAR to WORKS))
        assertEquals(NetworkNotice.Working(setOf(WIFI, CELLULAR)), hold(10, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `во время обрыва молчит и после него не повторяется`() {
        started()
        assertNull(hold(60, WIFI to SILENT, CELLULAR to SILENT, live = false))
        assertNull(hold(60, WIFI to WORKS, CELLULAR to WORKS))
    }

    @Test
    fun `пропала последняя сеть и записки нет`() {
        assertEquals(NetworkNotice.Working(setOf(WIFI)), hold(6, WIFI to WORKS))
        assertNull(hold(30))
    }

    @Test
    fun `без бондинга сетей не видно и сказать нечего`() {
        assertNull(hold(60))
    }
}
