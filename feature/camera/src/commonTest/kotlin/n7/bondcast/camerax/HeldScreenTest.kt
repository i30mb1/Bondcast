package n7.bondcast.camerax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Экран и кадр на iPhone: датчик положения против системы, которая экран не поворачивает. */
class HeldScreenTest {
    private val screen = HeldScreen()
    private var now = 0L

    /** Держим так [ms], датчик отвечает пять раз в секунду. Возвращает все просьбы перевернуть экран. */
    private fun hold(x: Double, y: Double, z: Double, shown: TopTo?, ms: Long = 1_200): List<TopTo> = buildList {
        val until = now + ms
        while (now <= until) {
            screen.see(x, y, z, shown, now)?.let(::add)
            now += 200
        }
    }

    @Test
    fun `замок поворота и телефон перевернули - переворачиваем сами`() {
        assertEquals(emptyList(), hold(-1.0, 0.0, 0.0, shown = TopTo.LEFT))
        assertEquals(TopTo.LEFT, screen.top)
        assertEquals(listOf(TopTo.RIGHT), hold(1.0, 0.0, 0.0, shown = TopTo.LEFT))
        assertEquals(TopTo.RIGHT, screen.top)
    }

    @Test
    fun `система повернула экран сама - кадр сразу за ней и просьб нет`() {
        hold(-1.0, 0.0, 0.0, shown = TopTo.LEFT)
        screen.see(1.0, 0.0, 0.0, TopTo.LEFT, now)
        assertEquals(TopTo.LEFT, screen.top)
        assertNull(screen.see(1.0, 0.0, 0.0, TopTo.RIGHT, now + 300))
        assertEquals(TopTo.RIGHT, screen.top)
    }

    @Test
    fun `пока экран поворачивается второй раз не просим а не вышло - повторяем`() {
        assertEquals(listOf(TopTo.RIGHT), hold(1.0, 0.0, 0.0, shown = TopTo.LEFT, ms = 2_800))
        assertEquals(listOf(TopTo.RIGHT), hold(1.0, 0.0, 0.0, shown = TopTo.LEFT, ms = 1_000))
    }

    @Test
    fun `вертикально и плашмя ничего не переворачиваем`() {
        hold(1.0, 0.0, 0.0, shown = TopTo.RIGHT)
        assertEquals(emptyList(), hold(0.0, -1.0, 0.0, shown = TopTo.RIGHT))
        assertEquals(emptyList(), hold(-0.2, 0.1, -0.97, shown = TopTo.RIGHT))
        assertEquals(TopTo.RIGHT, screen.top)
    }

    @Test
    fun `взмах телефоном не переворачивает`() {
        hold(-1.0, 0.0, 0.0, shown = TopTo.LEFT)
        assertEquals(emptyList(), hold(1.0, 0.0, 0.0, shown = TopTo.LEFT, ms = 400))
        assertEquals(emptyList(), hold(-1.0, 0.0, 0.0, shown = TopTo.LEFT))
        assertEquals(TopTo.LEFT, screen.top)
    }

    @Test
    fun `свёрнутое приложение и настройки - кадр за телефоном а экран не трогаем`() {
        hold(-1.0, 0.0, 0.0, shown = TopTo.LEFT)
        assertEquals(emptyList(), hold(1.0, 0.0, 0.0, shown = null))
        assertEquals(TopTo.RIGHT, screen.top)
    }

    @Test
    fun `на старте верим экрану пока датчик не уверен`() {
        assertNull(screen.top)
        assertNull(screen.see(0.0, -1.0, 0.0, TopTo.RIGHT, 0))
        assertEquals(TopTo.RIGHT, screen.top)
    }

    @Test
    fun `наклон вперёд при съёмке стороны не меняет`() {
        assertEquals(emptyList(), hold(-0.7, 0.05, 0.7, shown = TopTo.LEFT))
        assertEquals(TopTo.LEFT, screen.top)
    }
}
