package n7.bondcast.ui.components

import n7.bondcast.stream.HealthLevel
import n7.bondcast.stream.StreamPhase
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsSignalTest {

    private val live = StreamPhase.Live(sinceEpochMs = 0)

    @Test
    fun `во время обрыва горит один красный столбик`() {
        val signal = statsSignal(StreamPhase.Retrying(attempt = 5, cause = null), health = null)
        assertEquals(1, signal.bars)
        assertEquals(AttentionLevel.BAD, signal.attention)
    }

    @Test
    fun `обрыв важнее последнего хорошего замера`() {
        assertEquals(StatsSignal.BAD, statsSignal(StreamPhase.Retrying(attempt = 1, cause = null), HealthLevel.OK))
    }

    @Test
    fun `без эфира и при подключении столбики тусклые`() {
        for (phase in listOf(StreamPhase.Idle, StreamPhase.Connecting)) {
            val signal = statsSignal(phase, health = null)
            assertEquals(0, signal.bars, "$phase")
            assertEquals(AttentionLevel.NONE, signal.attention, "$phase")
        }
    }

    @Test
    fun `повторная попытка подключения остаётся красной`() {
        assertEquals(StatsSignal.BAD, statsSignal(StreamPhase.Connecting, health = null, reconnecting = true))
    }

    @Test
    fun `в эфире столбики показывают качество связи`() {
        assertEquals(StatsSignal.GOOD, statsSignal(live, HealthLevel.OK))
        assertEquals(StatsSignal.WARN, statsSignal(live, HealthLevel.WARN))
        assertEquals(StatsSignal.BAD, statsSignal(live, HealthLevel.BAD))
    }

    @Test
    fun `в эфире без замеров не пугаем`() {
        assertEquals(StatsSignal.GOOD, statsSignal(live, health = null))
    }
}
