package n7.bondcast.stream

import n7.bondcast.stream.ResizeSwitch.Companion.MAIN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResizeSwitchTest {
    private val switch = ResizeSwitch()

    @Test
    fun `пока новый не дал ключевого кадра в эфире старый`() {
        switch.begin(1)
        assertEquals(Handover.Pass, switch.onFrame(MAIN, false))
        assertEquals(Handover.Drop, switch.onFrame(1, false))
        assertEquals(MAIN, switch.current)
    }

    @Test
    fun `с ключевого кадра нового старый замолкает`() {
        switch.begin(1)
        assertEquals(Handover.Switched(MAIN), switch.onFrame(1, true))
        assertEquals(Handover.Drop, switch.onFrame(MAIN, false))
        assertEquals(Handover.Pass, switch.onFrame(1, false))
        assertNull(switch.next)
    }

    @Test
    fun `новая смена до стыка бросает прежнего кандидата`() {
        switch.begin(1)
        assertEquals(1, switch.begin(2))
        assertEquals(Handover.Drop, switch.onFrame(1, true))
        assertEquals(Handover.Switched(MAIN), switch.onFrame(2, true))
    }

    @Test
    fun `возврат к штатному ждёт его ключевого кадра`() {
        switch.begin(1)
        switch.onFrame(1, true)
        switch.begin(MAIN)
        assertEquals(Handover.Drop, switch.onFrame(MAIN, false))
        assertEquals(Handover.Pass, switch.onFrame(1, false))
        assertEquals(Handover.Switched(1), switch.onFrame(MAIN, true))
    }

    @Test
    fun `отмена оставляет прежнего`() {
        switch.begin(1)
        assertEquals(1, switch.cancel())
        assertEquals(Handover.Drop, switch.onFrame(1, true))
        assertEquals(Handover.Pass, switch.onFrame(MAIN, true))
    }

    @Test
    fun `ключевой пришёл перед отказом и смена вышла`() {
        switch.begin(1)
        assertEquals(Handover.Switched(MAIN), switch.onFrame(1, true))
        assertTrue(switch.giveUp(1))
        assertEquals(1, switch.current)
        assertEquals(Handover.Pass, switch.onFrame(1, false))
    }

    @Test
    fun `после отказа запоздавший ключевой выбрасывается`() {
        switch.begin(1)
        assertFalse(switch.giveUp(1))
        assertNull(switch.next)
        assertEquals(Handover.Drop, switch.onFrame(1, true))
        assertEquals(Handover.Pass, switch.onFrame(MAIN, false))
    }
}
