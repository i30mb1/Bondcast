package n7.bondcast.camerax

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.stream.CameraOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SecondCameraTest {

    private class FakePair(private val pairs: Boolean = true) : CameraPair {
        val opened = mutableListOf<Pair<String, String?>>()
        var shown = false
        var insetWorks = true
        var error: String? = null
        var errorClosesInset = false
        var errorOpensInset = false
        private var hasInset = false
        var gate: CompletableDeferred<Unit>? = null

        override fun cameras() = listOf(
            CameraOption("main", "Осн", isFront = false),
            CameraOption("tele", "Теле", isFront = false),
            CameraOption("front", "Фронт", isFront = true),
        )

        override fun canPair(mainId: String, insetId: String) = pairs

        override suspend fun open(mainId: String, insetId: String?): OpenedCameras {
            gate?.await()
            opened += mainId to insetId
            if (error == null) hasInset = insetId != null && insetWorks else if (errorClosesInset) hasInset = false else if (errorOpensInset) hasInset = true
            return OpenedCameras(error, hasInset)
        }

        override fun showInset(shown: Boolean) {
            this.shown = shown
        }

        override fun placeInset(layout: PipLayout) = Unit
    }

    private val pair = FakePair()
    private var reopened = 0

    private fun TestScope.second() = SecondCamera(pair, backgroundScope) { reopened++ }

    private fun SecondCamera.want(scope: TestScope, value: Boolean) {
        setWanted(value)
        scope.runCurrent()
    }

    private fun SecondCamera.air(scope: TestScope, value: Boolean) {
        setOnAir(value)
        scope.runCurrent()
    }

    @Test
    fun `кто вторую камеру не включал снимает одной`() = runTest {
        val second = second()
        assertNull(second.open("main"))
        second.air(this, true)
        second.air(this, false)
        assertEquals(listOf<Pair<String, String?>>("main" to null), pair.opened)
    }

    @Test
    fun `до эфира тумблер открывает и закрывает вторую камеру`() = runTest {
        val second = second()
        second.open("main")
        second.want(this, true)
        assertTrue(pair.shown)
        second.want(this, false)
        assertEquals(listOf("main" to null, "main" to "front", "main" to null), pair.opened)
        assertEquals(2, reopened)
    }

    @Test
    fun `включили до открытия камеры и она открылась сразу парой`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        assertEquals(listOf<Pair<String, String?>>("main" to "front"), pair.opened)
    }

    @Test
    fun `в эфире врезку прячут и возвращают без переоткрытия`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        second.want(this, false)
        assertFalse(pair.shown)
        second.want(this, true)
        assertTrue(pair.shown)
        assertEquals(1, pair.opened.size)
    }

    @Test
    fun `спрятанную в эфире закрывают после него`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        second.want(this, false)
        second.air(this, false)
        assertEquals("main" to null, pair.opened.last())
    }

    @Test
    fun `в эфире вторую камеру включают один раз и дальше только прячут`() = runTest {
        val second = second()
        second.open("main")
        second.air(this, true)
        second.want(this, true)
        assertTrue(second.wanted.value)
        assertNull(second.notice.value)
        assertEquals(1, reopened)
        repeat(3) {
            second.want(this, false)
            assertFalse(pair.shown)
            second.want(this, true)
            assertTrue(pair.shown)
        }
        assertEquals(listOf("main" to null, "main" to "front"), pair.opened)
    }

    @Test
    fun `в эфире включили и сразу передумали`() = runTest {
        val second = second()
        second.open("main")
        second.air(this, true)
        second.setWanted(true)
        second.setWanted(false)
        runCurrent()
        assertEquals(1, pair.opened.size)
        assertFalse(pair.shown)
        assertNull(second.notice.value)
    }

    @Test
    fun `передумали пока пара открывалась в эфире и врезка спряталась`() = runTest {
        val second = second()
        second.open("main")
        second.air(this, true)
        pair.gate = CompletableDeferred()
        second.want(this, true)
        second.want(this, false)
        pair.gate?.complete(Unit)
        runCurrent()
        assertFalse(pair.shown)
        assertFalse(second.wanted.value)
        assertEquals(listOf("main" to null, "main" to "front"), pair.opened)
        second.air(this, false)
        assertEquals("main" to null, pair.opened.last())
    }

    @Test
    fun `в эфире вдвоём не открылись и эфир идёт с одной`() = runTest {
        pair.insetWorks = false
        val second = second()
        second.open("main")
        second.air(this, true)
        second.want(this, true)
        assertFalse(second.wanted.value)
        assertFalse(pair.shown)
        assertEquals(PipNotice.FAILED, second.notice.value)
        assertEquals(2, pair.opened.size)
    }

    @Test
    fun `эфир начался раньше чем дошла очередь до второй камеры`() = runTest {
        val second = second()
        second.open("main")
        second.setWanted(true)
        second.setOnAir(true)
        runCurrent()
        assertTrue(second.wanted.value)
        assertEquals(listOf("main" to null, "main" to "front"), pair.opened)
    }

    @Test
    fun `смена камеры меняет их местами и в эфире`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("tele")
        second.air(this, true)
        second.open("front")
        second.open("tele")
        assertEquals(listOf<Pair<String, String?>>("tele" to "front", "front" to "tele", "tele" to "front"), pair.opened)
    }

    @Test
    fun `смена камеры в эфире оставляет спрятанную врезку спрятанной`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        second.want(this, false)
        second.open("tele")
        assertEquals("tele" to "front", pair.opened.last())
        assertFalse(pair.shown)
    }

    @Test
    fun `перегрев прячет врезку и сам её не возвращает`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        second.onHeat(CameraHeat.HOT)
        runCurrent()
        assertFalse(pair.shown)
        assertEquals(PipNotice.TOO_HOT, second.notice.value)
        assertEquals(1, pair.opened.size)
        second.want(this, true)
        assertTrue(pair.shown)
        assertNull(second.notice.value)
    }

    @Test
    fun `включённая на горячем телефоне уходит когда он греется дальше`() = runTest {
        val second = second()
        second.open("main")
        second.air(this, true)
        second.onHeat(CameraHeat.HOT)
        second.want(this, true)
        assertTrue(second.wanted.value)
        second.onHeat(CameraHeat.HOT)
        assertTrue(second.wanted.value)
        second.onHeat(CameraHeat.CRITICAL)
        runCurrent()
        assertFalse(pair.shown)
        assertEquals(PipNotice.TOO_HOT, second.notice.value)
        // остывает — это не новый перегрев
        second.onHeat(CameraHeat.HOT)
        second.want(this, true)
        assertTrue(second.wanted.value)
        assertNull(second.notice.value)
    }

    @Test
    fun `на раскалённом вторую камеру не включить и сказано почему`() = runTest {
        val second = second()
        second.open("main")
        second.onHeat(CameraHeat.CRITICAL)
        second.want(this, true)
        assertFalse(second.wanted.value)
        assertEquals(PipNotice.TOO_HOT, second.notice.value)
        assertEquals(1, pair.opened.size)
    }

    @Test
    fun `ошибка при включении в эфире оставила врезку подключённой и тумблер с ней совпадает`() = runTest {
        val second = second()
        second.open("main")
        second.air(this, true)
        pair.error = "сбой"
        pair.errorOpensInset = true
        second.want(this, true)
        assertEquals(second.wanted.value, pair.shown)
        pair.error = null
        second.want(this, false)
        assertFalse(pair.shown)
        second.air(this, false)
        assertEquals("main" to null, pair.opened.last())
    }

    @Test
    fun `вдвоём не открылись и тумблер выключен`() = runTest {
        pair.insetWorks = false
        val second = second()
        second.open("main")
        second.want(this, true)
        assertFalse(second.wanted.value)
        assertEquals(PipNotice.FAILED, second.notice.value)
    }

    @Test
    fun `вторая камера пропала в эфире`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        second.onLost()
        runCurrent()
        assertFalse(second.wanted.value)
        assertEquals(PipNotice.FAILED, second.notice.value)
        // основную при этом открыли заново: ручки камеры надо выставить снова
        assertEquals(1, reopened)
        // вернуть её можно в том же эфире
        second.want(this, true)
        assertTrue(second.wanted.value)
        assertNull(second.notice.value)
        assertEquals(2, pair.opened.size)
    }

    @Test
    fun `ошибка основной камеры доходит до движка а прежняя пара цела`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        pair.error = "занята"
        assertEquals("занята", second.open("tele"))
        assertTrue(second.wanted.value)
        pair.error = null
        second.open("tele")
        assertEquals("tele" to "front", pair.opened.last())
    }

    @Test
    fun `вторая закрылась вместе с неудачной сменой основной`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        pair.error = "занята"
        pair.errorClosesInset = true
        second.open("tele")
        assertFalse(second.wanted.value)
        assertEquals(PipNotice.FAILED, second.notice.value)
    }

    @Test
    fun `включили пока открывалась одна и пара открылась следом`() = runTest {
        val second = second()
        pair.gate = CompletableDeferred()
        val single = launch { second.open("main") }
        runCurrent()
        second.want(this, true)
        pair.gate?.complete(Unit)
        single.join()
        runCurrent()
        assertTrue(second.wanted.value)
        assertNull(second.notice.value)
        assertEquals("main" to "front", pair.opened.last())
    }

    @Test
    fun `весть о пропаже прежней пары не выключает новую`() = runTest {
        val second = second()
        second.want(this, true)
        second.open("main")
        second.air(this, true)
        pair.gate = CompletableDeferred()
        val next = launch { second.open("tele") }
        runCurrent()
        second.onLost()
        runCurrent()
        pair.gate?.complete(Unit)
        next.join()
        runCurrent()
        assertTrue(second.wanted.value)
        second.want(this, false)
        assertFalse(pair.shown)
    }

    @Test
    fun `отменённое открытие всё равно доводится до конца`() = runTest {
        val second = second()
        second.want(this, true)
        pair.gate = CompletableDeferred()
        val first = launch { second.open("main") }
        runCurrent()
        first.cancel()
        pair.gate?.complete(Unit)
        first.join()
        second.open("front")
        assertEquals(listOf<Pair<String, String?>>("main" to "front", "front" to "main"), pair.opened)
    }

    @Test
    fun `телефон без пары камер второй камеры не предлагает`() = runTest {
        val second = SecondCamera(FakePair(pairs = false), backgroundScope)
        val able = second()
        runCurrent()
        assertFalse(second.supported.value)
        assertTrue(able.supported.value)
    }
}
