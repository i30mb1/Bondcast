package n7.bondcast.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewerPictureTest {

    @Test
    fun `чем больше битрейт тем длиннее полоска`() {
        val bars = listOf(300, 800, 1_500, 3_000, 4_500, 8_000).map { viewerPicture(it, weak = false).bars }
        assertEquals(listOf(1, 2, 3, 4, 5, 5), bars)
    }

    @Test
    fun `слабая связь не бывает хорошей картинкой`() {
        assertEquals(ViewerPicture.BLURRY, viewerPicture(4_500, weak = true))
        assertEquals(ViewerPicture.AWFUL, viewerPicture(300, weak = true))
    }

    /** Заголовок «Связь слабая» и полоска считаются от одного числа. */
    @Test
    fun `где связь ещё не слабая там картинка не мутная`() {
        assertTrue(viewerPicture(WeakLink.SQUEEZED_KBPS, weak = false) >= ViewerPicture.FAIR)
        assertTrue(viewerPicture(WeakLink.SQUEEZED_KBPS - 1, weak = false) < ViewerPicture.FAIR)
    }

    @Test
    fun `полоска не дрожит от одной плохой секунды`() {
        val steady = SteadyPicture()
        steady.update(ViewerPicture.GREAT)
        repeat(10) {
            assertEquals(ViewerPicture.GREAT, steady.update(ViewerPicture.FAIR))
            assertEquals(ViewerPicture.GREAT, steady.update(ViewerPicture.GREAT))
        }
        steady.update(ViewerPicture.FAIR)
        assertEquals(ViewerPicture.BLURRY, steady.update(ViewerPicture.BLURRY))
    }

    @Test
    fun `вверх полоска идёт спокойнее чем вниз`() {
        val steady = SteadyPicture()
        steady.update(ViewerPicture.BLURRY)
        repeat(3) { assertEquals(ViewerPicture.BLURRY, steady.update(ViewerPicture.GOOD)) }
        assertEquals(ViewerPicture.GOOD, steady.update(ViewerPicture.GOOD))
    }

    @Test
    fun `обрыв виден сразу а без замеров полоски нет`() {
        val steady = SteadyPicture()
        assertNull(steady.update(null))
        assertEquals(ViewerPicture.FAIR, steady.update(ViewerPicture.FAIR))
        assertEquals(ViewerPicture.NONE, steady.update(ViewerPicture.NONE))
        assertEquals(ViewerPicture.GOOD, steady.update(ViewerPicture.GOOD))
    }
}
