package n7.bondcast.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class AirSettingsTest {

    private val tuned = StreamSettings(
        host = "203.0.113.7",
        streamName = "livestream",
        passphrase = "парольпароль",
        width = 1280,
        height = 720,
        fps = 60,
        videoBitrateKbps = 9_000,
        abrEnabled = false,
        minVideoBitrateKbps = 3_000,
        latencyMs = 4_000,
        bondingEnabled = true,
        srtlaHost = "203.0.113.7",
        homeHost = "192.168.1.10",
        expertMode = true,
    )

    @Test
    fun `у эксперта эфир идёт с его настройками`() {
        assertEquals(tuned, tuned.forAir())
    }

    @Test
    fun `у новичка качество автоматическое а сервер прежний`() {
        val auto = StreamSettings()
        val air = tuned.copy(expertMode = false).forAir()
        assertEquals(
            tuned.copy(
                expertMode = false,
                width = 1920,
                height = 1080,
                fps = 24,
                videoBitrateKbps = auto.videoBitrateKbps,
                abrEnabled = true,
                minVideoBitrateKbps = auto.minVideoBitrateKbps,
                latencyMs = auto.latencyMs,
            ),
            air,
        )
    }

    @Test
    fun `включил эксперта снова и ручные настройки вернулись`() {
        val saved = tuned.copy(expertMode = false)
        saved.forAir()
        assertEquals(tuned, saved.copy(expertMode = true).forAir())
    }
}
