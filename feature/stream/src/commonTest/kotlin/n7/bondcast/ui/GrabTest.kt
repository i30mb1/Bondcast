package n7.bondcast.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** За что берётся палец, когда мем и карточка рядом или друг на друге. */
class GrabTest {

    private val reach = GrabReach(slack = 8f, grip = 14f, gripTouch = 28f)
    private val meme = Rect(100f, 100f, 300f, 200f)

    /** Накрывает кружок мема: он в точке 300, 200. */
    private val over = Rect(200f, 160f, 500f, 240f)
    private val aside = Rect(600f, 400f, 800f, 460f)

    private fun grab(x: Float, y: Float, meme: Rect? = this.meme, card: Rect = aside) = grabAt(Offset(x, y), meme, card, reach)

    @Test
    fun `мем и карточка порознь`() {
        assertEquals(Grab.MEME, grab(150f, 150f))
        assertEquals(Grab.CARD, grab(700f, 430f))
        assertNull(grab(500f, 300f))
    }

    @Test
    fun `чуть мимо края тоже попал`() {
        assertEquals(Grab.MEME, grab(95f, 150f))
        assertEquals(Grab.CARD, grab(700f, 466f))
        assertNull(grab(700f, 470f))
    }

    @Test
    fun `кружок берётся с большим запасом`() {
        assertEquals(Grab.MEME_SIZE, grab(318f, 218f))
        assertNull(grab(322f, 222f))
    }

    @Test
    fun `кружок под карточкой берётся`() {
        assertEquals(Grab.MEME_SIZE, grab(300f, 200f, card = over))
        assertEquals(Grab.MEME_SIZE, grab(309f, 209f, card = over))
    }

    @Test
    fun `рядом с кружком берётся карточка`() {
        assertEquals(Grab.CARD, grab(315f, 200f, card = over))
        assertEquals(Grab.CARD, grab(285f, 200f, card = over))
        assertEquals(Grab.CARD, grab(480f, 230f, card = over))
    }

    @Test
    fun `общее место мема и карточки достаётся карточке`() {
        assertEquals(Grab.CARD, grab(220f, 170f, card = over))
    }

    @Test
    fun `маленький мем за середину двигают а не растягивают`() {
        val small = Rect(100f, 100f, 116f, 109f)
        assertEquals(Grab.MEME, grab(108f, 104f, small))
        assertEquals(Grab.MEME_SIZE, grab(118f, 111f, small))
        // под карточкой середина мема — это карточка
        assertEquals(Grab.CARD, grab(108f, 104f, small, card = Rect(50f, 80f, 250f, 140f)))
    }

    @Test
    fun `без мема есть только карточка`() {
        assertNull(grab(150f, 150f, meme = null))
        assertEquals(Grab.CARD, grab(700f, 430f, meme = null))
    }
}
