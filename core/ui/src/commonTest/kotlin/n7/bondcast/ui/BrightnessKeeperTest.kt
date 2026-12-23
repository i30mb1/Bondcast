package n7.bondcast.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class BrightnessKeeperTest {

    private var screen = 0.5
    private val keeper = BrightnessKeeper(read = { screen }, write = { screen = it })

    @Test
    fun `свернули приложение и яркость прежняя а вернулись снова выбранная`() {
        keeper.show()
        keeper.want(0.25f)
        assertEquals(0.25, screen)
        keeper.hide()
        assertEquals(0.5, screen)
        keeper.show()
        assertEquals(0.25, screen)
    }

    @Test
    fun `яркость поменяли пока приложение свёрнуто — возвращаем новую`() {
        keeper.show()
        keeper.want(0.25f)
        keeper.hide()
        screen = 0.75
        keeper.show()
        keeper.want(null)
        assertEquals(0.75, screen)
    }

    @Test
    fun `без выбора яркость не трогаем`() {
        keeper.show()
        screen = 0.75
        keeper.want(null)
        keeper.hide()
        assertEquals(0.75, screen)
    }

    @Test
    fun `несколько выборов подряд не портят исходную`() {
        keeper.show()
        keeper.want(0.25f)
        keeper.want(0.125f)
        keeper.want(null)
        assertEquals(0.5, screen)
    }

    @Test
    fun `выбор в свёрнутом приложении ждёт возврата`() {
        keeper.want(0.25f)
        assertEquals(0.5, screen)
        keeper.show()
        assertEquals(0.25, screen)
    }
}
