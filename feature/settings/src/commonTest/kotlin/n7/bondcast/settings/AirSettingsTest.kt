package n7.bondcast.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
                videoBitrateKbps = autoTopKbps,
                abrEnabled = true,
                minVideoBitrateKbps = auto.minVideoBitrateKbps,
                latencyMs = auto.latencyMs,
            ),
            air,
        )
    }

    @Test
    fun `прямой Twitch выше своего предела не поднимаем`() {
        val twitch = tuned.copy(expertMode = false, twitchDirectEnabled = true)
        assertEquals(4_500, twitch.forAir().videoBitrateKbps)
        assertEquals(9_000, twitch.copy(expertMode = true).forAir().videoBitrateKbps)
    }

    @Test
    fun `включил эксперта снова и ручные настройки вернулись`() {
        val saved = tuned.copy(expertMode = false)
        saved.forAir()
        assertEquals(tuned, saved.copy(expertMode = true).forAir())
    }

    @Test
    fun `выключенные экспертом ники у новичка на месте а размер его`() {
        val expert = tuned.copy(chatShowNicknames = false, chatOpacityPercent = 0, chatMessageLimit = 5, chatFontSizeSp = 20, chatChannel = "lena")
        assertEquals(expert, expert.forChat())
        val novice = expert.copy(expertMode = false).forChat()
        assertTrue(novice.chatShowNicknames)
        assertEquals(80, novice.chatOpacityPercent)
        assertEquals(30, novice.chatMessageLimit)
        assertEquals(20, novice.chatFontSizeSp)
        assertEquals("lena", novice.chatChannel)
    }

    @Test
    fun `в письме автору числа с которыми эфир шёл на самом деле`() {
        val expert = tuned.summaryForMail()
        assertTrue("режим: эксперт" in expert && "1280x720@60" in expert && "9000 кбит/с" in expert && "4000 мс" in expert, expert)
        val novice = tuned.copy(expertMode = false).summaryForMail()
        assertTrue("режим: новичок" in novice && "1920x1080@24" in novice && "$autoTopKbps кбит/с, ABR" in novice && "1000 мс" in novice, novice)
    }

    @Test
    fun `нетронутый битрейт эксперта выбирает автоматика а свой твёрдый`() {
        val untouched = StreamSettings(expertMode = true)
        assertEquals(autoTopKbps, untouched.forAir().videoBitrateKbps)
        assertEquals(null, untouched.hardLimitKbps)
        val chosen = untouched.copy(bitrateChosen = true)
        assertEquals(4_500, chosen.forAir().videoBitrateKbps)
        assertEquals(4_500, chosen.hardLimitKbps)
        assertEquals(6_000, untouched.copy(videoBitrateKbps = 6_000).hardLimitKbps)
        // новичка выбранное «Экспертом» не держит
        assertEquals(autoTopKbps, chosen.copy(expertMode = false).forAir().videoBitrateKbps)
        assertEquals(null, chosen.copy(expertMode = false).hardLimitKbps)
    }

    @Test
    fun `без подстройки под сеть нетронутый битрейт прежний`() {
        assertEquals(4_500, StreamSettings(expertMode = true, abrEnabled = false).forAir().videoBitrateKbps)
        assertEquals(4_500, StreamSettings(expertMode = true, twitchDirectEnabled = true).forAir().videoBitrateKbps)
    }

    @Test
    fun `про числа эксперта напоминаем только если они есть`() {
        assertFalse(StreamSettings().hasExpertNumbers)
        assertFalse(StreamSettings(host = "203.0.113.7", bondingEnabled = true, telemetryPassword = "p").hasExpertNumbers)
        assertFalse(StreamSettings(twitchDirectEnabled = true).hasExpertNumbers)
        assertTrue(StreamSettings(bitrateChosen = true).hasExpertNumbers)
        assertTrue(StreamSettings(videoBitrateKbps = 8_000).hasExpertNumbers)
        assertTrue(StreamSettings(latencyMs = 2_000).hasExpertNumbers)
        assertTrue(tuned.copy(expertMode = false).hasExpertNumbers)
    }

    @Test
    fun `размер кадра решает приложение пока эксперт его не выбрал`() {
        assertTrue(StreamSettings().forAir().resolutionByApp)
        assertTrue(StreamSettings(expertMode = true).forAir().resolutionByApp)
        // у новичка оставшееся от эксперта разрешение не действует
        assertTrue(tuned.copy(expertMode = false).forAir().resolutionByApp)
        assertFalse(tuned.forAir().resolutionByApp)
        assertFalse(StreamSettings(expertMode = true, width = 1920, height = 1440).forAir().resolutionByApp)
    }
}
