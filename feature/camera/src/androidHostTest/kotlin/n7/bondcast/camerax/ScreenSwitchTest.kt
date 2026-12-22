package n7.bondcast.camerax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenSwitchTest {

    private val calls = mutableListOf<String>()
    private val switch = ScreenSwitch()

    private fun output(name: String) = object : ScreenOutput {
        override fun show() {
            calls += "$name+"
        }

        override fun hide() {
            calls += "$name-"
        }
    }

    @Test
    fun `экран уже виден и камера сразу рисует`() {
        switch.onShown()
        switch.attach("тыл", output("тыл"))
        assertEquals(listOf("тыл+"), calls)
    }

    @Test
    fun `камера собрана при погашенном экране и ждёт его`() {
        switch.attach("тыл", output("тыл"))
        assertEquals(emptyList(), calls)
        switch.onShown()
        assertEquals(listOf("тыл+"), calls)
    }

    @Test
    fun `экран погас и включился`() {
        switch.onShown()
        switch.attach("тыл", output("тыл"))
        switch.onHidden()
        switch.onShown()
        assertEquals(listOf("тыл+", "тыл-", "тыл+"), calls)
    }

    @Test
    fun `переворот при погашенном экране превью не будит`() {
        switch.onShown()
        switch.attach("тыл", output("тыл"))
        switch.onHidden()
        switch.onTurned("тыл")
        assertEquals(listOf("тыл+", "тыл-"), calls)
    }

    @Test
    fun `новая картинка появилась раньше чем ушла старая`() {
        switch.attach("тыл", output("тыл"))
        switch.onShown()
        switch.onShown()
        switch.onHidden()
        assertEquals(listOf("тыл+", "тыл+"), calls)
    }

    @Test
    fun `старая камера уходит последней и новую не трогает`() {
        switch.onShown()
        switch.attach("тыл", output("тыл"))
        switch.attach("фронт", output("фронт"))
        switch.onTurned("тыл")
        assertFalse(switch.detach("тыл"))
        assertTrue(switch.isOwner("фронт"))
        switch.onHidden()
        assertEquals(listOf("тыл+", "фронт+", "фронт-"), calls)
    }
}
