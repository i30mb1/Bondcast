package n7.bondcast.faces

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class FaceModelTest {

    /** Поток модели, который работает, когда скажем. */
    private val works = ArrayDeque<() -> Unit>()
    private val found = ArrayList<Pair<Float, Long>>()

    private fun model(open: () -> (String, Long) -> List<Face>) =
        FaceModel(open, onFaces = { faces, timeNs -> faces.forEach { found += it.eyesX to timeNs } }, run = { works += it })

    @Test
    fun `кадр не дошёл до модели — она свободна для следующего`() {
        val model = model { error("не дошло") }
        assertFails { model.offer(2f, 1) { throw Error("нет памяти") } }
        var asked = 0
        repeat(2) { model.offer(2f, 1) { asked++; null } }
        assertEquals(2, asked)
    }

    @Test
    fun `пока модель занята кадры пропускаются`() {
        val model = model { { _, _ -> listOf(head(100f, 50f, 20f)) } }
        val shots = ArrayList<String?>()
        fun offer(name: String, timeNs: Long) = model.offer(2f, timeNs) { last -> shots += last; name }
        offer("первый", 1)
        offer("второй", 2)
        works.removeFirst()()
        offer("третий", 3)
        // картинку отдали переснять, и точки уже в пикселях кадра, а время — того кадра, что сняли
        assertEquals(listOf(null, "первый"), shots)
        assertEquals(listOf(200f to 1L), found)
        assertEquals(1, works.size)
    }

    @Test
    fun `модель сорвалась — следующий кадр разбирает та же`() {
        var opened = 0
        var isBad = true
        val model = model {
            opened++
            { _, _ -> if (isBad) throw Error("не разобрала") else listOf(head(100f, 50f, 20f)) }
        }
        repeat(2) { i ->
            model.offer(1f, i.toLong()) { "кадр" }
            works.removeFirst()()
            isBad = false
        }
        assertEquals(1, opened)
        assertEquals(1, found.size)
    }

    @Test
    fun `картинка для модели той же формы и не крупнее кадра`() {
        val big = ModelSize(1920, 1080)
        assertEquals(960 to 540, big.width to big.height)
        assertEquals(2f, big.scale)
        val small = ModelSize(640, 360)
        assertEquals(640 to 360, small.width to small.height)
        assertEquals(1f, small.scale)
        assertTrue(ModelSize(1080, 1920).height == 960)
    }
}
