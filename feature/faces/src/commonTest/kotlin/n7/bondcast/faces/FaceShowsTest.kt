package n7.bondcast.faces

import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Платформа здесь — запись в журнал: проверяем, что и в каком порядке показ у неё просит. */
class FaceShowsTest {

    private class Picture(val name: String) : ArtTexture

    private class Output : ArtSurface {
        override val width = 1920
        override val height = 1080
    }

    private val log = ArrayList<String>()
    private val tracker = FaceTracker()
    private var isLate = false
    private var damaged = emptySet<FaceLook>()
    private var isRefused = false
    private var artNs = 5_000_000_000L
    private val lights = ArrayList<Boolean>()
    private val built = ArrayList<FaceLook>()

    /** Что собрано и ещё не отпущено, по порядку. */
    private val alive = ArrayList<FaceLook>()

    /** Чьи лица достались эффекту. */
    private val drawnIds = ArrayList<List<Int>>()

    private inner class Art(private val look: FaceLook) : FaceArt {
        init {
            alive += look
        }

        override val lengthNs get() = artNs
        override val isBroken get() = look in damaged
        override fun prepare(width: Int, height: Int) = !isBroken
        override fun restart() = Unit
        override fun draw(frame: ArtFrame, faces: List<ArtFace>, passedNs: Long) {
            log += "эффект на ${(frame.picture as Picture).name}"
            drawnIds += faces.map { it.id }
        }
        override fun release() {
            alive -= look
        }
    }

    private inner class Gpu : ShowGpu {
        override val slots = object : FrameSlots {
            val pictures = arrayOfNulls<Picture>(HeldFrames.SLOTS)
            override fun make(slot: Int, width: Int, height: Int) = Unit
            override fun put(slot: Int, picture: ArtTexture) {
                log += "придержать"
                pictures[slot] = picture as Picture
            }
            override fun picture(slot: Int): ArtTexture = checkNotNull(pictures[slot])
            override fun release() = Unit
        }
        override val pace = object : GpuPace {
            override val isBehind get() = isLate
            override fun mark() = Unit
            override fun forget() = Unit
        }
        override fun shoot(frame: ArtFrame) {
            log += "снимок"
        }
        override fun art(variant: ArtVariant): FaceArt {
            lights += variant.isLight
            built += variant.look
            return Art(variant.look)
        }
        override fun begin() {
            log += "начать"
        }
        override fun end() {
            log += "отдать"
            check(!isRefused) { "чип отказал" }
        }
        override fun copy(frame: ArtFrame) {
            log += "как есть ${(frame.picture as Picture).name}"
        }
        override fun release() = Unit
    }

    private val shows = FaceShows(tracker, isHot = { false }) { Gpu() }
    private var number = 0
    private var timeNs = 1_000_000_000L

    /** Начать показ и сразу бросить: вид собран. */
    private fun TestScope.show(look: FaceLook) {
        val playing = play(look = look)
        repeat(3) { draw(listOf(face(500f, 100f))) }
        playing.cancel()
        runCurrent()
    }

    /** Следующий кадр камеры; что при этом просили у платформы. */
    private fun draw(faces: List<Face>, stepNs: Long = 33_000_000): List<String> {
        timeNs += stepNs
        tracker.update(faces, timeNs)
        log.clear()
        shows.draw(null, ArtFrame(Picture("${number++}"), Output(), timeNs))
        return log.toList()
    }

    private fun face(x: Float, radius: Float): Face {
        val points = head(x, 500f, radius)
        return Face.of(mesh = FloatArray(Face.MESH_POINTS * 3)) { points.x(it) to points.y(it) }
    }

    private fun TestScope.play(target: FaceTarget = FaceTarget.MAIN, look: FaceLook = FaceLook.VOMIT) =
        async { runCatching { shows.play(look, target) } }.also { runCurrent() }

    @Test
    fun `первый кадр сорвался — показ не начался и следующий удаётся`() = runTest {
        val me = listOf(face(500f, 100f))
        isRefused = true
        val playing = async { runCatching { shows.play(FaceLook.VOMIT, FaceTarget.MAIN) { error("начался") } } }.also { runCurrent() }
        repeat(3) { draw(me) }
        assertEquals("как есть 2", log.last())
        assertIs<NoEffectException>(playing.await().exceptionOrNull())

        isRefused = false
        var isStarted = false
        val next = async { shows.play(FaceLook.VOMIT, FaceTarget.MAIN) { isStarted = true } }.also { runCurrent() }
        repeat(3) { draw(me) }
        runCurrent()
        assertTrue(isStarted)
        next.cancel()
    }

    @Test
    fun `сорвался уже идущий — это показ а не отказ`() = runTest {
        val me = listOf(face(500f, 100f))
        val playing = play()
        repeat(3) { draw(me) }
        runCurrent()
        isRefused = true
        draw(me)
        assertTrue(playing.await().isSuccess)
    }

    @Test
    fun `сломанную сборку пробуем заново один раз`() = runTest {
        damaged = setOf(FaceLook.VOMIT)
        repeat(4) {
            val playing = play()
            draw(emptyList())
            assertIs<NoEffectException>(playing.await().exceptionOrNull())
        }
        assertEquals(2, lights.size)
    }

    @Test
    fun `снимок для модели — раньше эффекта и картинка отстаёт плавно`() = runTest {
        val playing = play()
        val me = listOf(face(500f, 100f))
        // места под кадры заводятся по два
        assertEquals(listOf("снимок", "как есть 0"), draw(me))
        assertEquals(listOf("снимок", "как есть 1"), draw(me))
        assertEquals(listOf("снимок", "начать", "придержать", "эффект на 2", "отдать"), draw(me))
        assertEquals(listOf("2", "3", "3"), List(3) { draw(me).first { "эффект" in it }.removePrefix("эффект на ") })
        playing.cancel()
    }

    @Test
    fun `прохожий поближе не перехватывает эффект`() = runTest {
        val playing = play()
        repeat(4) { draw(listOf(face(500f, 100f))) }
        repeat(4) { draw(listOf(face(500f, 100f), face(1500f, 200f))) }
        assertEquals(1, drawnIds.distinct().size)
        playing.cancel()

        // а у всех — у обоих
        val all = play(FaceTarget.ALL)
        repeat(4) { draw(listOf(face(500f, 100f), face(1500f, 200f))) }
        assertEquals(2, drawnIds.last().size)
        all.cancel()
    }

    @Test
    fun `отыграл — придержанные кадры выходят без эффекта`() = runTest {
        artNs = 200_000_000
        val playing = play()
        val me = listOf(face(500f, 100f))
        val all = ArrayList<List<String>>()
        while (!playing.isCompleted) {
            all += draw(me)
            runCurrent()
        }
        val tail = all.takeLastWhile { asked -> asked.none { "эффект" in it } }
        assertEquals(listOf("снимок", "начать", "придержать", "как есть ${number - 3}", "отдать"), tail[tail.size - 2])
        assertEquals(listOf("снимок", "как есть ${number - 1}"), tail.last())
        assertTrue(playing.await().isSuccess)
        assertFalse(shows.isActive)
    }

    @Test
    fun `собранными держим два последних вида`() = runTest {
        for (look in listOf(FaceLook.VOMIT, FaceLook.HOLE, FaceLook.VOMIT, FaceLook.GUM)) show(look)
        assertEquals(listOf(FaceLook.VOMIT, FaceLook.GUM), alive)
        assertEquals(3, lights.size)
    }

    @Test
    fun `сломанный вид не вытесняет собранные`() = runTest {
        damaged = setOf(FaceLook.GUM)
        repeat(3) { for (look in listOf(FaceLook.VOMIT, FaceLook.GUM, FaceLook.HOLE)) show(look) }
        assertEquals(listOf(FaceLook.VOMIT, FaceLook.HOLE), alive)
        // жвачка — дважды, и второй раз стоил места дыре; дальше всё готово
        assertEquals(listOf(FaceLook.VOMIT, FaceLook.GUM, FaceLook.HOLE, FaceLook.GUM, FaceLook.HOLE), built)
    }

    @Test
    fun `телефон не успевал — следующий показ попроще`() = runTest {
        val me = listOf(face(500f, 100f))
        val first = play()
        repeat(6) { draw(emptyList()) }
        repeat(3) { draw(me) }
        isLate = true
        repeat(LateFrames.SLOW) { draw(me, stepNs = 70_000_000) }
        isLate = false
        assertTrue(shows.isActive)
        val second = play()
        assertTrue(first.isCompleted)
        repeat(3) { draw(me) }
        assertEquals(listOf(false, true), lights)
        second.cancel()
        runCurrent()
        // у радуги программы те же, а у дыры свои
        show(FaceLook.RAINBOW)
        show(FaceLook.HOLE)
        assertEquals(listOf(false, true, true, false), lights)
    }

    @Test
    fun `свернули приложение — показ кончается сразу`() = runTest {
        val me = listOf(face(500f, 100f))
        val playing = play()
        repeat(4) { draw(me) }
        shows.setAway(true)
        runCurrent()
        // он уже был на экране, поэтому это не отказ
        assertTrue(playing.await().isSuccess)
        assertEquals(listOf("как есть ${number}"), draw(me))
    }

    @Test
    fun `в свёрнутом приложении заказ отклоняется до начала а после возврата играет`() = runTest {
        // лицо ещё искали
        val searching = play()
        draw(emptyList())
        shows.setAway(true)
        runCurrent()
        assertTrue(searching.await().exceptionOrNull() is NoEffectException)
        assertTrue(play().await().exceptionOrNull() is NoEffectException)
        assertFalse(shows.isActive)

        shows.setAway(false)
        val playing = play()
        repeat(4) { draw(listOf(face(500f, 100f))) }
        assertTrue(shows.isActive && drawnIds.isNotEmpty())
        playing.cancel()
    }
}
