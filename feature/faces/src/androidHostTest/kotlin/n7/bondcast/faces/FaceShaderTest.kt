package n7.bondcast.faces

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import n7.bondcast.overlay.ShaderFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Сам GL здесь — пустые заглушки: проверяем, кто чем владеет и чем кончается показ. */
class FaceShaderTest {

    private class Art(val isLight: Boolean, val home: String) : FaceArt {
        override val lengthNs = 5_000_000_000L
        override var isBroken = false
        var drawn = 0
        var releasedIn: String? = null
        var problem: Throwable? = null
        override fun prepare(width: Int, height: Int) = !isBroken
        override fun restart() = Unit
        override fun draw(frame: ArtFrame, faces: List<ArtFace>, passedNs: Long) {
            problem?.let { throw it }
            drawn++
        }
        override fun release() {
            releasedIn = current
        }
    }

    private val arts = ArrayList<Art>()
    private val tracker = FaceTracker()
    private var isHot = false
    private var timeNs = 1_000_000_000L
    private val shader = FaceShader(
        arts = { Art(it.isLight, current).also { made -> arts += made } },
        finder = { error("до модели здесь не доходит") },
        isHot = { isHot },
        tracker = tracker,
        context = { current },
    )

    private val face = Face.of(mesh = FloatArray(Face.MESH_POINTS * 3)) { part -> part.ordinal * 10f to part.ordinal * 7f }

    private fun draw(context: String = "a", hasFace: Boolean = true) {
        current = context
        timeNs += 33_000_000
        if (hasFace) tracker.update(listOf(face), timeNs)
        shader.draw(ShaderFrame(1, 0, 1920, 1080, timeNs))
    }

    private fun TestScope.play(): Deferred<Result<Unit>> =
        async { runCatching { shader.play(FaceLook.VOMIT, FaceTarget.MAIN) } }.also { runCurrent() }

    @Test
    fun `два контекста не трогают чужого и отпускают каждый своё`() = runTest {
        val playing = play()
        repeat(3) { draw("a") }
        draw("b")
        draw("a")
        draw("b")
        assertEquals(listOf("a", "b"), arts.map { it.home })
        current = "a"
        shader.release()
        assertEquals("a", arts[0].releasedIn)
        assertNull(arts[1].releasedIn)
        // показ пережил смену камеры, и новое не собирается заново
        val before = arts[1].drawn
        draw("b")
        assertEquals(before + 1, arts[1].drawn)
        assertEquals(2, arts.size)
        current = "b"
        shader.release()
        assertEquals("b", arts[1].releasedIn)
        playing.cancel()
    }

    @Test
    fun `ошибка посреди показа — показ кончился и следующий собран заново`() = runTest {
        val first = play()
        repeat(3) { draw() }
        arts[0].problem = OutOfMemoryError("нет памяти")
        draw()
        // корутина ещё не проснулась, а кадры идут
        repeat(3) { draw() }
        assertEquals(1, arts.size)
        assertEquals("a", arts[0].releasedIn)
        assertTrue(first.await().isSuccess)
        assertFalse(shader.isActive)

        val second = play()
        repeat(3) { draw() }
        assertEquals(2, arts.size)
        assertTrue(arts[1].drawn > 0)
        second.cancel()
    }

    @Test
    fun `видеочип не умеет — ошибка до начала`() = runTest {
        val other = FaceShader(
            arts = { variant -> Art(variant.isLight, current).also { it.isBroken = true } },
            finder = { error("до модели здесь не доходит") },
            isHot = { false },
            context = { current },
        )
        val result = async { runCatching { other.play(FaceLook.VOMIT, FaceTarget.MAIN) } }
        runCurrent()
        other.draw(ShaderFrame(1, 0, 1920, 1080, timeNs))
        assertIs<NoEffectException>(result.await().exceptionOrNull())
    }

    @Test
    fun `новый показ сменяет прежний и тот не висит`() = runTest {
        val first = play()
        repeat(3) { draw() }
        val second = play()
        assertTrue(first.isCompleted)
        assertTrue(shader.isActive)
        second.cancel()
        runCurrent()
        assertFalse(shader.isActive)
    }

    @Test
    fun `перегрет — вид попроще и тяжёлый отпущен`() = runTest {
        play()
        repeat(3) { draw() }
        isHot = true
        val second = play()
        repeat(3) { draw() }
        assertEquals(listOf(false, true), arts.map { it.isLight })
        assertEquals("a", arts[0].releasedIn)
        second.cancel()
    }

    private companion object {
        /** Контекст GL у потока. */
        var current = "a"
    }
}
