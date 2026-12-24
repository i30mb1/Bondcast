package n7.bondcast.stream

import n7.bondcast.memes.AirState
import kotlin.test.Test
import kotlin.test.assertEquals

class MemesAirTest {

    @Test
    fun `мем играет только когда эфир видят`() {
        assertEquals(AirState.LIVE, airState(StreamPhase.Live(0), stillPicture = false))
        assertEquals(AirState.WAITING, airState(StreamPhase.Live(0), stillPicture = true))
        assertEquals(AirState.WAITING, airState(StreamPhase.Connecting, stillPicture = false))
        assertEquals(AirState.WAITING, airState(StreamPhase.Retrying(1, null), stillPicture = false))
    }

    @Test
    fun `эфира нет — замершая картинка из прошлого ничего не значит`() {
        assertEquals(AirState.OFF, airState(StreamPhase.Idle, stillPicture = true))
    }
}
