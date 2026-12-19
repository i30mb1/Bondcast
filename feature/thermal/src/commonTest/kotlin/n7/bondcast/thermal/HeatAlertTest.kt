package n7.bondcast.thermal

import kotlin.test.Test
import kotlin.test.assertEquals

class HeatAlertTest {

    private fun alert(status: Int, headroom: Float? = null, battery: Float? = null) = ThermalState(status, headroom, battery).alert

    @Test
    fun `обычный эфир не тревожит`() {
        // замер на телефоне: 24 кадра 1080p уровень 0 и запас до 0,94
        assertEquals(HeatAlert.NONE, alert(ThermalStatus.NONE, 0.75f, 37f))
        assertEquals(HeatAlert.NONE, alert(ThermalStatus.LIGHT, 0.94f, 39f))
    }

    @Test
    fun `уровень системы решает и без запаса`() {
        assertEquals(HeatAlert.NONE, alert(ThermalStatus.LIGHT))
        assertEquals(HeatAlert.WARN, alert(ThermalStatus.MODERATE))
        assertEquals(HeatAlert.BAD, alert(ThermalStatus.SEVERE))
        assertEquals(HeatAlert.BAD, alert(ThermalStatus.SHUTDOWN))
        assertEquals(HeatAlert.BAD, alert(ThermalStatus.SEVERE, 0.5f))
    }

    @Test
    fun `запас вплотную к сильному нагреву предупреждает раньше уровня`() {
        assertEquals(HeatAlert.WARN, alert(ThermalStatus.NONE, 0.98f))
        assertEquals(HeatAlert.BAD, alert(ThermalStatus.NONE, 1.2f))
    }

    @Test
    fun `тёплая батарея сама по себе не повод`() {
        assertEquals(HeatAlert.NONE, alert(ThermalStatus.NONE, battery = 41f))
    }

    @Test
    fun `нечисло от системы не тревожит`() {
        assertEquals(HeatAlert.NONE, alert(ThermalStatus.NONE, Float.NaN))
    }
}
