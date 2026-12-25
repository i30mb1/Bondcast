package n7.bondcast.ui

import n7.bondcast.settings.CardPlace
import kotlin.test.Test
import kotlin.test.assertEquals

/** Место примера, когда его меняют и на телефоне, и в панели. */
class SharedPlaceTest {

    private val start = CardPlace(0.5f, 0.5f)
    private val first = CardPlace(0.52f, 0.5f)
    private val second = CardPlace(0.54f, 0.5f)
    private val panel = CardPlace(0f, 1f)
    private val place = SharedPlace(start)

    private fun step(to: CardPlace) {
        place.move(to)
        assertEquals(to, place.save())
    }

    @Test
    fun `правка из панели видна сразу`() {
        place.onStored(panel)
        assertEquals(panel, place.shown)
    }

    @Test
    fun `вернувшийся первый шаг не отменяет второй`() {
        step(first)
        step(second)
        place.onStored(first)
        assertEquals(second, place.shown)
        place.onStored(second)
        assertEquals(second, place.shown)
    }

    @Test
    fun `вернувшийся шаг не отменяет начатый следующий`() {
        step(first)
        place.move(second)
        place.onStored(first)
        assertEquals(second, place.shown)
        assertEquals(second, place.save())
    }

    @Test
    fun `после своих шагов панель снова слышно`() {
        step(first)
        step(second)
        // первую запись настройки пропустили
        place.onStored(second)
        place.onStored(first)
        assertEquals(first, place.shown)
    }

    @Test
    fun `пока держат правка из панели ждёт`() {
        place.hold()
        place.onStored(panel)
        assertEquals(start, place.shown)
        place.release()
        assertEquals(panel, place.shown)
    }

    @Test
    fun `сдвинули после правки из панели и осталось своё`() {
        place.hold()
        place.onStored(panel)
        place.move(first)
        place.save()
        assertEquals(first, place.shown)
        place.onStored(first)
        assertEquals(first, place.shown)
    }

    @Test
    fun `вернули на прежнее место поверх правки из панели`() {
        place.hold()
        place.onStored(panel)
        place.move(start)
        assertEquals(start, place.save())
        place.onStored(start)
        assertEquals(start, place.shown)
    }

    @Test
    fun `панель записала раньше нас и в конце видно наше`() {
        step(first)
        place.onStored(panel)
        place.onStored(first)
        assertEquals(first, place.shown)
    }

    @Test
    fun `отменённый жест возвращает прежнее место`() {
        place.move(first)
        place.release()
        assertEquals(start, place.shown)
    }

    @Test
    fun `шаг в край ничего не ждёт из настроек`() {
        step(first)
        place.onStored(first)
        // дальше края не сдвинуть: место то же, и настройки промолчат
        step(first)
        step(second)
        place.onStored(second)
        place.onStored(first)
        assertEquals(first, place.shown)
    }

    @Test
    fun `повтор тех же настроек ничего не меняет`() {
        step(first)
        place.onStored(start)
        assertEquals(first, place.shown)
    }
}
