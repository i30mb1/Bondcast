package n7.bondcast.faces

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FaceShowTest {

    private val show = FaceShow(ArtVariant(FaceLook.VOMIT, isLight = false), FaceTarget.MAIN)
    private var isStarted = false

    private suspend fun play() = show.play { isStarted = true }

    @Test
    fun `долгая сборка не отнимает времени у поиска лица`() = runTest {
        launch {
            delay(3_500)
            show.prepared()
            delay(1_500)
            show.started(1, LENGTH_NS)
            show.shown()
            delay(5_000)
            show.finish()
        }
        play()
        assertTrue(isStarted)
        assertEquals(10_000, currentTime)
    }

    @Test
    fun `не собрался — это не нет лица`() = runTest {
        assertFailsWith<NoEffectException> { play() }
        assertEquals(4_000, currentTime)
    }

    @Test
    fun `лица нет — ждём две секунды от готовности`() = runTest {
        show.prepared()
        assertFailsWith<NoFaceException> { play() }
        assertEquals(2_000, currentTime)
    }

    @Test
    fun `сломался до начала — ошибка сразу`() = runTest {
        launch {
            delay(100)
            show.fail()
        }
        assertFailsWith<NoEffectException> { play() }
        assertEquals(100, currentTime)
        assertFalse(isStarted)
    }

    @Test
    fun `сломался на первом кадре — показ не начался`() = runTest {
        show.prepared()
        show.started(1, LENGTH_NS)
        launch {
            delay(100)
            show.fail()
        }
        assertFailsWith<NoEffectException> { play() }
        assertFalse(isStarted)
    }

    @Test
    fun `сломался посреди показа — просто кончился`() = runTest {
        show.prepared()
        show.started(1, LENGTH_NS)
        show.shown()
        launch {
            delay(700)
            show.fail()
        }
        play()
        assertTrue(isStarted)
        assertEquals(700, currentTime)
    }

    @Test
    fun `сменили другим — прежний не висит`() = runTest {
        show.prepared()
        show.started(1, LENGTH_NS)
        show.shown()
        launch {
            delay(700)
            show.replace()
        }
        play()
        assertEquals(700, currentTime)
        assertTrue(show.isOver)
    }

    @Test
    fun `кадры перестали приходить — показ кончается сам`() = runTest {
        show.prepared()
        show.started(1, LENGTH_NS)
        show.shown()
        launch {
            repeat(60) {
                delay(33)
                show.seen()
            }
        }
        play()
        // длина эффекта и секунда запаса
        assertEquals(6_000, currentTime)
        assertTrue(show.isOver)
    }

    @Test
    fun `кадры идут медленно — показ доигрывает`() = runTest {
        show.prepared()
        show.started(1, LENGTH_NS)
        show.shown()
        launch {
            repeat(40) {
                delay(500)
                show.seen()
            }
            show.finish()
        }
        play()
        assertEquals(20_000, currentTime)
    }

    private companion object {
        const val LENGTH_NS = 5_000_000_000L
    }
}
