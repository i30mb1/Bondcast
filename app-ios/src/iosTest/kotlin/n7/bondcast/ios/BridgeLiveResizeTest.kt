package n7.bondcast.ios

import kotlinx.coroutines.runBlocking
import n7.bondcast.stream.VideoSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Смена кадра через мост на Swift: что получает лестница, когда мост ответил и когда промолчал. */
class BridgeLiveResizeTest {
    private val full = VideoSize(1920, 1080)

    private fun tract(answer: ((Boolean) -> Unit) -> Unit) =
        BridgeLiveResizeTract(object : BridgeLiveResize {
            override fun resizeVideo(width: Int, height: Int, done: (Boolean) -> Unit) = answer(done)
        }, { full }, waitMs = 50)

    @Test
    fun `мост ответил и кадр сменился`() = runBlocking {
        val tract = tract { it(true) }
        assertEquals(VideoSize(1280, 720), tract.resize(720))
        assertEquals(VideoSize(1280, 720), tract.current)
    }

    @Test
    fun `мост промолчал и смена не вышла а не висит`() = runBlocking {
        var late: ((Boolean) -> Unit)? = null
        val tract = tract { late = it }
        assertNull(tract.resize(720))
        assertNull(tract.current)
        // поздний ответ после отказа ничего не ломает
        late?.invoke(true)
        assertNull(tract.current)
    }
}
