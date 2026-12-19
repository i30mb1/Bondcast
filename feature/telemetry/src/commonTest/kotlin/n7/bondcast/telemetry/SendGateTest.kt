package n7.bondcast.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SendGateTest {

    private val gate = SendGate()

    private fun seconds(count: Int, rtt: Int = 48, buffer: Int = 110) =
        repeat(count) { gate.onSecond(testSecond(rtt, buffer), latencyMs = 1_000) }

    @Test
    fun `спокойная сеть даёт отправлять понемногу`() {
        seconds(20)

        val budget = gate.budget()

        assertTrue(budget in 1..32 * 1024, "$budget")
    }

    @Test
    fun `сразу после подключения идёт разгон — данным рано`() {
        seconds(9)
        assertEquals(0, gate.budget())
        seconds(1)
        assertTrue(gate.budget() > 0)
        gate.onConnected()
        seconds(9)
        assertEquals(0, gate.budget())
    }

    @Test
    fun `после снижения битрейта ждём десять секунд а подъём не мешает`() {
        seconds(20)
        gate.onBitrate(3600, 2000)
        seconds(9)
        assertEquals(0, gate.budget())
        gate.onBitrate(2000, 2400)
        seconds(1)
        assertTrue(gate.budget() > 0)
    }

    @Test
    fun `растущая задержка и полный буфер закрывают отправку`() {
        seconds(20)
        seconds(1, rtt = 48 + 60)
        assertEquals(0, gate.budget())
        seconds(3)
        assertTrue(gate.budget() > 0)
        seconds(1, buffer = 400)
        assertEquals(0, gate.budget())
    }

    @Test
    fun `обрыв связи закрывает отправку`() {
        seconds(20)
        gate.onSecond(emptySecond, 1_000)
        assertEquals(0, gate.budget())
    }

    @Test
    fun `без новой секунды второй раз не пускаем`() {
        seconds(20)
        assertTrue(gate.budget() > 0)
        assertEquals(0, gate.budget())
    }

    @Test
    fun `сколько бы ни накопилось порция — не больше 50 мс эфира`() {
        // десять минут молчали: раньше здесь набиралось 32 КБ, и на 800 кбит/с очередь доходила до 200 мс
        repeat(600) { gate.onSecond(testSecond().copy(bitrateKbps = 800), latencyMs = 1_000) }

        val budget = gate.budget()

        assertTrue(budget in 1_000..800 * 50 / 8, "$budget")
    }
}
