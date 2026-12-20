package n7.bondcast.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class AutoTopTest {
    @Test
    fun `потолок автоматики на Android`() {
        assertEquals(8_000, StreamSettings().forAir().videoBitrateKbps)
    }
}
