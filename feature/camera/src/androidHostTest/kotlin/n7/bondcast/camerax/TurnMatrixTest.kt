package n7.bondcast.camerax

import kotlin.test.Test
import kotlin.test.assertEquals

class TurnMatrixTest {

    private fun at(degrees: Int, x: Float, y: Float): Pair<Float, Float> {
        val m = turnMatrix(degrees)
        return m[0] * x + m[4] * y + m[12] to m[1] * x + m[5] * y + m[13]
    }

    @Test
    fun `стоящий кадр не меняется`() = assertEquals(.2f to .9f, at(0, .2f, .9f))

    @Test
    fun `верх берём там, откуда его принесёт поворот по часовой`() {
        val top = .5f to 1f
        assertEquals(0f to .5f, at(90, top.first, top.second))
        assertEquals(.5f to 0f, at(180, top.first, top.second))
        assertEquals(1f to .5f, at(270, top.first, top.second))
    }

    @Test
    fun `обратный поворот возвращает точку`() {
        for (turn in listOf(0, 90, 180, 270)) {
            val (x, y) = at(turn, .25f, .75f)
            assertEquals(.25f to .75f, at(-turn, x, y))
        }
    }

    /** Поворот сенсора под эфир, как его считает CameraX: у фронтальной камеры экран крутится в обратную сторону. */
    private fun sensorTurn(sensor: Int, isFront: Boolean, screen: Int) = (if (isFront) sensor + screen else sensor - screen + 360) % 360

    @Test
    fun `слой оверлеев стоит прямо любым боком и с одной камерой и с двумя`() {
        for ((sensor, isFront) in listOf(90 to false, 270 to true)) for (screen in listOf(90, 270)) for (isComposed in listOf(false, true)) {
            val sensorDegrees = sensorTurn(sensor, isFront, screen)
            // две камеры CameraX поворачивает до эффекта, одну — после
            val before = if (isComposed) sensorDegrees else 0
            val after = sensorDegrees - before
            assertEquals(after, turnAfterEffect(sensorDegrees, isComposed), "сенсор $sensor, экран $screen, две камеры $isComposed")
        }
    }

    @Test
    fun `вверх ногами одну камеру доворачиваем а две уже стоят прямо`() {
        assertEquals(180, turnAfterEffect(sensorTurn(90, isFront = false, screen = 270), isComposed = false))
        assertEquals(0, turnAfterEffect(sensorTurn(90, isFront = false, screen = 270), isComposed = true))
        assertEquals(0, turnAfterEffect(null, isComposed = false))
    }
}
